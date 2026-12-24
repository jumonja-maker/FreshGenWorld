package dev.freshgenerator.flower;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.tree.FreshWorldConfig;
import dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory;
import dev.freshgenerator.tree.PlayerBuildGuard;
import dev.freshgenerator.underground.FreshWorld;
import dev.freshgenerator.underground.FreshWorldSettings;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.FlowerBedBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.lighting.LevelLightEngine;

/**
 * Only roots authored by FlowerPatches get an age. Never infer ownership from a block,
 * an old save, a player's planting or a neighbouring flower. A perennial keeps its block
 * throughout the cycle. Picking or replacing it irrevocably cancels this root.
 */
public final class FlowerLife {
    private FlowerLife() {}

    static final int LIMIT = 24;
    private static final long DAY = 24_000L;
    private static final Map<ServerLevel, LinkedHashSet<ChunkPos>> ACTIVE = new IdentityHashMap<>();

    record Root(int address, String species, int stage, long due, float wet, boolean bank, boolean seed,
                int generation) {
        static final Codec<Root> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.INT.fieldOf("pos").forGetter(Root::address),
                Codec.STRING.fieldOf("species").forGetter(Root::species),
                Codec.intRange(0, 3).fieldOf("stage").forGetter(Root::stage),
                Codec.LONG.fieldOf("due").forGetter(Root::due),
                Codec.FLOAT.fieldOf("wet").forGetter(Root::wet),
                Codec.BOOL.fieldOf("bank").forGetter(Root::bank),
                Codec.BOOL.fieldOf("seed").forGetter(Root::seed),
                Codec.intRange(0, 2).optionalFieldOf("generation", 0).forGetter(Root::generation)
        ).apply(i, Root::new));

        // Old saves already recorded spent seeds and sterile offspring. Keep both sterile.
        Root(int address, String species, int stage, long due, float wet, boolean bank, boolean seed) {
            this(address, species, stage, due, wet, bank, seed, 0);
        }

        Root noSeed() { return seed ? new Root(address, species, stage, due, wet, bank, false, generation) : this; }

        boolean canScatter(float sky, float fitness) {
            return generation < 2 && canSeed(sky, fitness) && (generation == 0 || fitness >= .80f);
        }

        Root offspring(int position, long firstDue, float moisture, float sourceFitness, float fitness) {
            boolean fertile = generation == 0 && sourceFitness >= .80f && fitness >= .80f;
            return new Root(position, species, 0, firstDue, moisture, bank, fertile, generation + 1);
        }
    }

    private static final class Data {
        static final AttachmentType<List<Root>> ROOTS = AttachmentRegistry.createPersistent(
                Identifier.parse("freshgenerator:wild_blooms"), Root.CODEC.listOf(0, LIMIT));
    }

    public static void register() {
        Data.ROOTS.identifier();
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> {
            if (hasRoots(chunk) && FreshWorld.is(level.getChunkSource().getGenerator())
                    && FreshWorldSettings.of(level).flowersEnabled())
                ACTIVE.computeIfAbsent(level, key -> new LinkedHashSet<>()).add(chunk.getPos());
        });
        ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
            var queue = ACTIVE.get(level);
            if (queue != null) queue.remove(chunk.getPos());
        });
        ServerLevelEvents.UNLOAD.register((server, level) -> ACTIVE.remove(level));
        ServerTickEvents.END_LEVEL_TICK.register(FlowerLife::tick);
    }

    static int local(BlockPos p) { return p.getY() << 8 | (p.getZ() & 15) << 4 | (p.getX() & 15); }

    private static BlockPos position(ChunkPos chunk, int address) {
        return new BlockPos(chunk.getMinBlockX() + (address & 15), address >> 8,
                chunk.getMinBlockZ() + (address >> 4 & 15));
    }

    private static List<Root> roots(ChunkAccess chunk) {
        List<Root> data = ((AttachmentTarget)chunk).getAttached(Data.ROOTS);
        return data == null ? List.of() : data;
    }

    static boolean hasRoots(ChunkAccess chunk) { return !roots(chunk).isEmpty(); }

    private static void store(ChunkAccess chunk, List<Root> records) {
        var target = (AttachmentTarget)chunk;
        if (records.isEmpty()) target.removeAttached(Data.ROOTS);
        else target.setAttached(Data.ROOTS, List.copyOf(records));
    }

    public static int stage(ServerLevel level, BlockPos pos) {
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk != null) for (Root root : roots(chunk)) if (root.address == local(pos)) return root.stage;
        return -1;
    }

    static int initial(double roll) { return roll < .09 ? 0 : roll < .25 ? 1 : roll < .91 ? 2 : 3; }

    static long duration(int stage, float fitness) {
        long base = stage == 2 ? DAY * 3 : DAY;
        return Math.round(base * (1.0 + .6 * (1 - Math.clamp(fitness, 0f, 1f))));
    }

    // Game-time phenology. Woody stems resprout before a short flush, while an annual
    // sunflower spends longer building its stalk. Each clock also starts partway through a phase.
    static long duration(FlowerKind kind, int stage, float fitness) {
        double pace = switch (kind) {
            case WILDFLOWERS, DANDELION, AZURE_BLUET -> .78;
            case PINK_PETALS -> stage == 2 ? .72 : .85;
            case RED_TULIP, ORANGE_TULIP, WHITE_TULIP, PINK_TULIP, LILY_OF_THE_VALLEY -> stage == 2 ? .74 : .94;
            case LILAC, ROSE_BUSH -> stage == 0 ? .85 : stage == 2 ? .86 : 1.22;
            case SUNFLOWER -> stage < 2 ? 1.38 : 1.08;
            case BLUE_ORCHID, PEONY, ALLIUM -> stage < 2 ? 1.17 : .94;
            default -> 1.0;
        };
        return Math.round(duration(stage, fitness) * pace);
    }

    /** One candidate founder per chunk. Only the first offspring can carry one more seed. */
    public static void generated(ChunkAccess chunk, BlockPos pos, FlowerKind kind, float wet, boolean bank, long seed) {
        if (!managed(kind) || !chunk.getPos().equals(ChunkPos.containing(pos))) return;
        synchronized (chunk) {
            var old = roots(chunk);
            if (old.size() >= LIMIT) return;
            int local = local(pos);
            for (var root : old) if (root.address == local) return;
            int stage = initial(GradientNoise.unit(seed ^ 0x464C4147, pos.getX(), pos.getZ()));
            boolean fertile = old.isEmpty() && GradientNoise.unit(seed ^ 0x53454544, pos.getX(), pos.getZ()) < .25;
            var copy = new ArrayList<>(old);
            // Defer the clock until the first active server tick. Generation order cannot age the stand.
            copy.add(new Root(local, kind.key(), stage, PENDING, wet, bank, fertile));
            store(chunk, copy);
        }
    }

    static boolean vacant(BlockState bottom, BlockState top, BlockState soil) {
        return bottom.isAir() && top.isAir() && (soil.is(Blocks.GRASS_BLOCK) || soil.is(Blocks.DIRT)
                || soil.is(Blocks.MUD) || soil.is(Blocks.PODZOL) || soil.is(Blocks.MOSS_BLOCK));
    }

    // Earlier saves can have already planted roots at LIGHT with their first tick still due.
    private static final long PENDING = -2L;

    // A restart between FEATURES and SPAWN may change the world setting. Discard only
    // unplaced proposals, never a planted root (including its initial -1 clock).
    static List<Root> plantedOnly(List<Root> records) {
        for (var root : records) if (root.due == PENDING)
            return records.stream().filter(r -> r.due != PENDING).toList();
        return records;
    }

    /** After LIGHT all neighbouring FEATURES have finished. Only plant on vacant soil. */
    public static void finishWildflowers(ChunkAccess chunk, StaticCache2D<GenerationChunkHolder> cache,
                                         LevelLightEngine lighting, ServerLevel level) {
        var proposals = roots(chunk);
        if (proposals.isEmpty()) return;
        if (!FreshWorldSettings.of(level).flowersEnabled()) {
            var planted = plantedOnly(proposals);
            if (planted != proposals) store(chunk, planted);
            return;
        }
        var skylight = lighting.getLayerListener(LightLayer.SKY);
        var accepted = new ArrayList<Root>(proposals.size());
        for (var root : proposals) {
            var p = position(chunk.getPos(), root.address);
            if (p.getY() <= chunk.getMinY() || p.getY() >= chunk.getMaxY()) continue;
            FlowerKind kind;
            try { kind = FlowerKind.valueOf(root.species.toUpperCase(java.util.Locale.ROOT)); }
            catch (IllegalArgumentException unknown) { continue; }
            if (!managed(kind)) continue;
            if (root.due != PENDING) {
                if (intact(kind, chunk.getBlockState(p), chunk.getBlockState(p.above()))) accepted.add(root);
                continue;
            }
            if (!vacant(chunk.getBlockState(p), chunk.getBlockState(p.above()), chunk.getBlockState(p.below()))) continue;
            // A neighbour's late tree can cover the patch, but a clearing beside it
            // can still admit enough diffuse light for shade-tolerant species.
            int central = canopy(chunk, p, true);
            if (central < 0) continue;
            int around = 0;
            for (var dir : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                var q = p.relative(dir, 2);
                int cx = q.getX() >> 4, cz = q.getZ() >> 4;
                var other = chunk.getPos().equals(ChunkPos.containing(q)) ? chunk :
                        cache.contains(cx, cz) ? cache.get(cx, cz).getChunkIfPresentUnchecked(ChunkStatus.FEATURES) : null;
                around += other == null ? central : canopy(other, q, false);
            }
            float exposure = lightAtRoot(skylight.getLightValue(p), canopyLight(central, around));
            float wet = Math.min(1, root.wet + .12f * (1 - exposure));
            kind = underCanopy(kind, wet, exposure);
            if (kind == null) continue;
            var state = plantState(kind, p, kind.suitability(wet, exposure), false);
            if (plant(chunk, null, p, state))
                accepted.add(new Root(root.address, kind.key(), root.stage, -1, wet, root.bank, root.seed));
        }
        store(chunk, accepted);
    }

    static BlockState plantState(FlowerKind kind, BlockPos p, float fitness, boolean newborn) {
        var state = kind.block.defaultBlockState();
        if (!kind.carpet()) return state;
        int facing = (int)(4 * GradientNoise.unit(0x42454446, p.asLong(), kind.ordinal()));
        int amount = newborn ? 1 : kind.stems(fitness, (float)GradientNoise.unit(0x42454441, p.asLong(), kind.ordinal()));
        return state.setValue(FlowerBedBlock.FACING, Direction.from2DDataValue(facing))
                .setValue(FlowerBedBlock.AMOUNT, amount);
    }

    static boolean intact(FlowerKind kind, BlockState lower, BlockState upper) {
        return lower.is(kind.block) && (!(kind.block instanceof DoublePlantBlock)
                || lower.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.LOWER
                && upper.is(kind.block) && upper.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.UPPER);
    }

    // At LIGHT write only the owning protochunk. On the server send both blocks to clients,
    // keeping neighbour updates out of the half-built plant. Roll back only our own states.
    private static boolean plant(ChunkAccess chunk, ServerLevel live, BlockPos p, BlockState lower) {
        var top = p.above();
        var bottomAir = chunk.getBlockState(p);
        var topAir = chunk.getBlockState(top);
        if (!bottomAir.isAir() || !topAir.isAir()) return false;
        boolean tall = lower.getBlock() instanceof DoublePlantBlock;
        if (live != null && !tall) return live.setBlock(p, lower, Block.UPDATE_ALL) && chunk.getBlockState(p) == lower;
        write(chunk, live, p, lower);
        if (chunk.getBlockState(p) != lower) return false;
        if (!tall) return true;
        if (chunk.getBlockState(top) == topAir) {
            var upper = lower.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER);
            write(chunk, live, top, upper);
            if (chunk.getBlockState(top) == upper) {
                if (chunk.getBlockState(p) == lower) return true;
                write(chunk, live, top, topAir);
            }
        }
        if (chunk.getBlockState(p) == lower) write(chunk, live, p, bottomAir);
        return false;
    }

    private static void write(ChunkAccess chunk, ServerLevel live, BlockPos p, BlockState state) {
        if (live == null) chunk.setBlockState(p, state, Block.UPDATE_CLIENTS);
        else live.setBlock(p, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
    }

    private static int canopy(ChunkAccess chunk, BlockPos p, boolean central) {
        // Never prime a neighbour's heightmap from this chunk's generation worker.
        int top = chunk.hasPrimedHeightmap(Heightmap.Types.WORLD_SURFACE)
                ? chunk.getHeight(Heightmap.Types.WORLD_SURFACE, p.getX() & 15, p.getZ() & 15)
                : chunk.getMaxY();
        int layers = 0;
        var q = p.mutable();
        for (int h = p.getY() + 2; h <= top; h++) {
            var state = chunk.getBlockState(q.setY(h));
            if (state.isAir()) continue;
            if (state.is(BlockTags.LEAVES)) layers++;
            else if (state.isSolidRender() || state.is(BlockTags.LOGS))
                return central && h <= p.getY() + 14 ? -1 : 11;
            else if (!state.is(BlockTags.FLOWERS) && state.getFluidState().isEmpty()) layers++;
            if (layers >= 10) return 10;
        }
        return layers;
    }

    static float canopyLight(int overhead, int neighbours) {
        // A clearing admits side light, unlike a small hole in a continuous crown.
        return Math.clamp(1f - (2 * overhead + neighbours) / 48f, 0, 1);
    }

    static float lightAtRoot(int sky, float canopy) {
        if (sky < 4) return 0;
        return Math.max(.25f, .72f * (sky / 15f) + .28f * canopy);
    }

    static FlowerKind underCanopy(FlowerKind kind, float wet, float sky) {
        if (sky < .25f) return null;
        if (kind.carpet()) return kind.suitability(wet, sky) >= .24f ? kind : null;
        if (sky < .57f || sky < .68f && kind.light > .8f)
            return wet >= .44f ? FlowerKind.LILY_OF_THE_VALLEY : null;
        if (kind == FlowerKind.LILY_OF_THE_VALLEY && sky > .83f)
            return wet >= .77f ? FlowerKind.BLUE_ORCHID : FlowerKind.AZURE_BLUET;
        return kind.suitability(wet, sky) >= .24f ? kind : null;
    }

    static List<Root> retire(List<Root> old, int local) {
        for (var root : old) if (root.address == local) {
            // No later seed may recreate a picked plant even if another root survives.
            return old.stream().filter(r -> r.address != local).map(Root::noSeed).toList();
        }
        return old;
    }

    private static boolean managed(FlowerKind kind) {
        return kind != null && kind.seasonal();
    }

    public static void replaced(ChunkAccess chunk, BlockPos pos, BlockState old) {
        if (!managed(FlowerKind.of(old.getBlock()))) return;
        boolean upper = old.hasProperty(DoublePlantBlock.HALF) && old.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.UPPER;
        replaced(chunk, upper ? pos.below() : pos);
    }

    private static void replaced(ChunkAccess chunk, BlockPos pos) {
        // Even in a paused world, a player's replant must not inherit the previous clock.
        synchronized (chunk) {
            var old = roots(chunk);
            var remaining = retire(old, local(pos));
            if (old == remaining) return;
            store(chunk, remaining);
        }
    }

    /** One loaded stand per tick. No tickets, no volume scan and at most one phase after an absence. */
    private static void tick(ServerLevel level) {
        var queue = ACTIVE.get(level);
        if (queue == null || queue.isEmpty()) return;
        var pos = queue.removeFirst();
        if (!level.isPositionTickingWithEntitiesLoaded(pos.pack())) {
            queue.addLast(pos);
            return;
        }
        var chunk = level.getChunkSource().getChunkNow(pos.x(), pos.z());
        if (chunk == null || !hasRoots(chunk)) return;
        queue.addLast(pos);
        advance(level, chunk, level.getGameTime());
    }

    static void advance(ServerLevel level, LevelChunk chunk, long now) {
        if (!FreshWorldSettings.of(level).flowersEnabled()) return;
        var old = roots(chunk);
        ArrayList<Root> next = null;
        BlockPos source = null;
        Root parent = null;
        for (int i = 0; i < old.size(); i++) {
            var root = old.get(i);
            if (now < root.due) continue;
            var p = position(chunk.getPos(), root.address);
            var kind = FlowerKind.of(chunk.getBlockState(p).getBlock());
            if (!managed(kind) || !kind.key().equals(root.species)
                    || !intact(kind, chunk.getBlockState(p), chunk.getBlockState(p.above()))) {
                replaced(chunk, p);
                return;
            }
            if (!enabled(level, chunk, p, root.bank)) continue;
            float sky = level.getBrightness(LightLayer.SKY, p) / 15f;
            float fitness = kind.suitability(root.wet, sky);
            int stage = root.stage;
            if (root.due >= 0 && (stage >= 2 || sky >= .24f && fitness >= .14f)) stage = (stage + 1) & 3;
            boolean dispersing = root.seed && stage == 3 && root.stage == 2;
            if (dispersing && root.canScatter(sky, fitness) && old.size() < LIMIT) {
                parent = root;
                source = p;
            }
            double part = root.due < 0 ? .12 + .88 * GradientNoise.unit(level.getSeed(), root.address, chunk.getPos().pack()) : 1;
            long due = now + Math.round(part * duration(kind, stage, fitness));
            if (next == null) next = new ArrayList<>(old);
            next.set(i, new Root(root.address, root.species, stage, due, root.wet, root.bank,
                    root.seed && !dispersing, root.generation));
        }
        if (next == null) return;
        store(chunk, next);
        if (source != null) disperse(level, chunk, source, parent, now);
    }

    private static boolean enabled(ServerLevel level, LevelChunk chunk, BlockPos p, boolean bank) {
        var cfg = FreshWorldSettings.of(level);
        var id = chunk.getBiome(p.getX(), p.getY(), p.getZ())
                .unwrapKey().map(key -> key.identifier().toString()).orElse("");
        return enabled(cfg, id, bank);
    }

    static boolean enabled(FreshWorldConfig cfg, String id, boolean bank) {
        return cfg.flowersEnabled() && cfg.isDecorEnabled(id, DecorCategory.GROUND_FLORA)
                && (!bank || cfg.isDecorEnabled(id, DecorCategory.HYDRO_DECOR));
    }

    // Both the seed bearer and the landing site must suit this species. A forest lily
    // can establish under a canopy where the same light would suppress a poppy.
    static boolean canSeed(float sky, float fitness) {
        return sky >= .24f && fitness >= .60f;
    }

    // Two blocks of separation, with one block of sideways drift. The parent stays
    // outside the destination's competition check, even on a diagonal.
    static BlockPos landingColumn(BlockPos origin, int slot) {
        int drift = slot % 3 - 1;
        return switch (slot / 3) {
            case 0 -> origin.offset(2, 0, drift);
            case 1 -> origin.offset(-2, 0, drift);
            case 2 -> origin.offset(drift, 0, 2);
            default -> origin.offset(drift, 0, -2);
        };
    }

    private static void disperse(ServerLevel level, LevelChunk chunk, BlockPos origin, Root parent, long now) {
        var flower = chunk.getBlockState(origin);
        var kind = FlowerKind.of(flower.getBlock());
        if (!managed(kind) || !kind.key().equals(parent.species) || !intact(kind, flower, chunk.getBlockState(origin.above()))
                || roots(chunk).size() >= LIMIT || !enabled(level, chunk, origin, parent.bank)
                || !level.getWorldBorder().isWithinBounds(origin)) return;
        float sourceSky = level.getBrightness(LightLayer.SKY, origin) / 15f;
        float sourceFitness = kind.suitability(parent.wet, sourceSky);
        if (!parent.canScatter(sourceSky, sourceFitness) || PlayerBuildGuard.nearArtificial(level, origin, 4)
                || PlayerBuildGuard.isShadedByArtificial(level, origin)) return;
        int start = (int)(GradientNoise.unit(level.getSeed(), origin.asLong(), 0x44524946L) * 12);
        for (int k = 0; k < 12; k++) {
            var p = landingColumn(origin, (start + k * 5) % 12);
            if (!chunk.getPos().equals(ChunkPos.containing(p))) continue;
            if (chunk.getBlockState(p).is(Blocks.GRASS_BLOCK)) p = p.above();
            else if (chunk.getBlockState(p.below()).isAir()) p = p.below();
            if (p.getY() <= level.getMinY() || p.getY() >= level.getMaxY()
                    || !level.getWorldBorder().isWithinBounds(p) || !chunk.getBlockState(p).isAir()
                    || !chunk.getBlockState(p.above()).isAir() || !chunk.getBlockState(p.below()).is(Blocks.GRASS_BLOCK)
                    || !enabled(level, chunk, p, parent.bank) || !flower.canSurvive(level, p)) continue;
            if (kind == FlowerKind.PINK_PETALS && !chunk.getBiome(origin.getX(), origin.getY(), origin.getZ())
                    .equals(chunk.getBiome(p.getX(), p.getY(), p.getZ()))) continue;
            float sky = level.getBrightness(LightLayer.SKY, p) / 15f;
            // A bank seed only lands directly at the water's edge (distance 1 in FlowerPatches).
            float wet = parent.bank ? Math.max(parent.wet, .904f) : parent.wet;
            float fitness = kind.suitability(wet, sky);
            if (!parent.canScatter(sky, fitness) || !clearPatch(level, p, parent.bank)
                    || PlayerBuildGuard.nearArtificial(level, p, 4)
                    || PlayerBuildGuard.isShadedByArtificial(level, p)) continue;
            if (plant(chunk, level, p, plantState(kind, p, fitness, true))) {
                var copy = new ArrayList<>(roots(chunk));
                copy.add(parent.offspring(local(p), now + duration(kind, 0, fitness), wet, sourceFitness, fitness));
                store(chunk, copy);
            }
            return;
        }
    }

    private static boolean clearPatch(ServerLevel level, BlockPos center, boolean bank) {
        boolean water = false;
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            var p = center.offset(x, 0, z);
            var chunk = level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
            if (chunk == null || chunk.getBlockState(p).is(BlockTags.FLOWERS)
                    || chunk.getBlockState(p.below()).is(BlockTags.FLOWERS)
                    || chunk.getBlockState(p.above()).is(BlockTags.FLOWERS)) return false;
            if (water || Math.abs(x) + Math.abs(z) != 1) continue;
            for (int dy = 1; dy <= 2; dy++) {
                var q = p.below(dy);
                var fluid = chunk.getBlockState(q).getFluidState();
                if (!fluid.is(net.minecraft.tags.FluidTags.WATER) || !fluid.isSource()) continue;
                var cover = chunk.getBlockState(q.above());
                if (!cover.isAir() && !cover.is(Blocks.LILY_PAD)) continue;
                if (!bank) return false;
                if (freshWater(level, q)) {
                    water = true;
                    break;
                }
            }
        }
        return !bank || water;
    }

    private static boolean freshWater(ServerLevel level, BlockPos p) {
        var source = level.getChunkSource();
        if (!(source.getGenerator() instanceof net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator noise))
            return false;
        var field = dev.freshgenerator.hydrology.HydrologyDensity.field(source.randomState(), noise.generatorSettings().value());
        // A seed must never force a cold hydrology tile to be built on the tick thread.
        if (field == null || !field.ready(p.getX(), p.getZ())) return false;
        var column = new dev.freshgenerator.core.hydro.HydroField.Column();
        field.column(p.getX(), p.getZ(), column);
        return column.water == p.getY() && (column.kind == dev.freshgenerator.core.hydro.HydroField.RIVER
                || column.kind == dev.freshgenerator.core.hydro.HydroField.LAKE);
    }
}
