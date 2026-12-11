package dev.freshgenerator.underground;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.lighting.LightEngine;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluids;

import java.util.List;
import java.util.function.ToIntFunction;

/** Thread-safe stability pass for icicles and detached cold fragments, executed inside {@code ChunkStatus.FEATURES}
 * (under Minecraft's 3x3 region lock, before {@code LIGHT} runs) — zero cross-thread PalettedContainer races and
 * zero post-light shadow artefacts. */
public final class IcicleStability {
    private static final int LIMIT = 4, REACH = 15 - LIMIT - 1, SIDE = 16 + 2 * REACH;
    private static final int WEAK_LIMIT = 7; // glow_lichen (7), amethyst_cluster (5): reach <= 3 blocks
    private static final int MAX_DETACHED = 4;
    private static final int FEATURES_MAX_DETACHED = 8;
    private static final Direction[] DIRECTIONS = Direction.values();
    private IcicleStability() { }

    /** Run icicle heat cleanup and detached ice-scrap cleanup safely inside FEATURES (3x3 WorldGenRegion lock). */
    static void finishInFeatures(WorldGenLevel level, ChunkAccess chunk, int x0, int z0, List<BoundingBox> boxes) {
        ChunkAccess[] neighbours = null;
        int cx0 = x0 >> 4, cz0 = z0 >> 4;
        var pieces = boxes == null ? List.<BoundingBox>of() : boxes;
        for (int s = 0; s < chunk.getSectionsCount(); s++) {
            var section = chunk.getSection(s);
            if (section.hasOnlyAir()) continue;
            boolean icicles = section.maybeHas(b -> b.is(Blocks.ICICLE));
            boolean detached = section.maybeHas(IcicleStability::fragmentMaterial)
                    && section.maybeHas(BlockState::isAir)
                    && section.getBiomes().maybeHas(b -> b.is(CaveBiomes.ICE_CAVES) || b.is(CaveBiomes.UPPER_ICE_CAVES));
            if (!icicles && !detached) continue;
            if (neighbours == null) {
                neighbours = new ChunkAccess[9];
                for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++)
                    neighbours[(dz + 1) * 3 + dx + 1] = dx == 0 && dz == 0 ? chunk : level.getChunk(cx0 + dx, cz0 + dz);
            }
            if (icicles) cleanSectionFast(chunk, s, neighbours, p -> 0);
            if (detached) removeDetached(chunk, s, neighbours, pieces, FEATURES_MAX_DETACHED);
        }
    }

    private static boolean fragment(BlockState s) { return s.is(Blocks.PACKED_ICE) || s.is(Blocks.BRITTLE_ICE); }
    private static boolean fragmentMaterial(BlockState s) { return fragment(s) || s.is(Blocks.SNOW); }

    static void removeDetached(ChunkAccess chunk, int s, ChunkAccess[] neighbours, List<BoundingBox> pieces) {
        removeDetached(chunk, s, neighbours, pieces, MAX_DETACHED);
    }

    static void removeDetached(ChunkAccess chunk, int s, ChunkAccess[] neighbours, List<BoundingBox> pieces, int maxBlocks) {
        var section = chunk.getSection(s);
        var p = new BlockPos.MutableBlockPos();
        long[] component = new long[maxBlocks];
        int y0 = chunk.getMinY() + 16 * s;
        int minX = chunk.getPos().getMinBlockX(), minZ = chunk.getPos().getMinBlockZ();
        for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
            // A detached finite component has an exposed top AND an exposed bottom/side on its first block.
            if (!fragmentMaterial(section.getBlockState(x, y, z))) continue;
            if (y < 15 ? !section.getBlockState(x, y + 1, z).isAir() : !chunk.getBlockState(p.set(minX + x, y0 + y + 1, minZ + z)).isAir()) continue;
            // Fast skip for solid cave floors: if the block directly below is solid stone/deepslate/calcite, cannot be detached.
            if (y > 0) {
                var below = section.getBlockState(x, y - 1, z);
                if (!below.isAir() && !fragmentMaterial(below)) continue;
            }
            int wx = minX + x, wy = y0 + y, wz = minZ + z;
            int count = detachedSize(chunk, neighbours, pieces, wx, wy, wz, p, component);
            for (int k = 0; k < count; k++) chunk.setBlockState(p.set(component[k]), Blocks.CAVE_AIR.defaultBlockState(), 2);
        }
    }

    /** Remove only a small connected piece whose entire exterior is actual air. Water, ice bearing a
     * crystal, larger formations and any group continuing into a neighbour retain their original shape. */
    private static int detachedSize(ChunkAccess center, ChunkAccess[] neighbours, List<BoundingBox> pieces,
                                    int x, int y, int z, BlockPos.MutableBlockPos p, long[] component) {
        component[0] = BlockPos.asLong(x, y, z);
        int count = 1;
        boolean hasIce = false;
        for (int k = 0; k < count; k++) {
            p.set(component[k]);
            int px = p.getX(), py = p.getY(), pz = p.getZ();
            hasIce |= fragment(center.getBlockState(p));
            var biome = center.getBiome(px, py, pz);
            if (!biome.is(CaveBiomes.ICE_CAVES) && !biome.is(CaveBiomes.UPPER_ICE_CAVES)) return 0;
            for (var box : pieces) if (box.isInside(p)) return 0;
            for (Direction d : DIRECTIONS) {
                int xx = px + d.getStepX(), yy = py + d.getStepY(), zz = pz + d.getStepZ();
                int i = (xx >> 4) - center.getPos().x() + 1, j = (zz >> 4) - center.getPos().z() + 1;
                var c = neighbours[3 * j + i];
                if (c == null || yy < c.getMinY() || yy > c.getMaxY()) return 0;
                var state = c.getBlockState(p.set(xx, yy, zz));
                if (state.isAir()) continue;
                if (c != center || !fragmentMaterial(state)) return 0;
                long point = p.asLong();
                int index = 0;
                while (index < count && component[index] != point) index++;
                if (index < count) continue;
                if (count == component.length) return 0;
                component[count++] = point;
            }
        }
        return hasIce ? count : 0;
    }

    static void cleanSection(ChunkAccess chunk, int sectionIndex, ChunkAccess[] neighbours, ToIntFunction<BlockPos> light) {
        cleanSectionFast(chunk, sectionIndex, neighbours, light);
    }

    private static void cleanSectionFast(ChunkAccess chunk, int sectionIndex, ChunkAccess[] neighbours, ToIntFunction<BlockPos> light) {
        int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ();
        int y0 = chunk.getMinY() + 16 * sectionIndex;
        // Two-tier check: only run full 36x36x36 BFS if any neighbouring section has a bright emitter (light > 7 or lava).
        // Weak emitters (glow_lichen=7, amethyst_cluster=5) can only reach Manhattan distance <= 3 blocks!
        boolean hasBright = false, hasWeak = false;
        LevelChunkSection[] sections = new LevelChunkSection[27];
        for (int k = 0; k < 9; k++) {
            var ch = neighbours[k];
            if (ch == null) continue;
            for (int v = -1; v <= 1; v++) {
                int idx = ch.getSectionIndex(y0 + v * 16);
                if (idx < 0 || idx >= ch.getSectionsCount()) continue;
                var sec = ch.getSection(idx);
                sections[(v + 1) * 9 + k] = sec;
                if (!hasBright && sec.maybeHas(s -> s.getLightEmission() > WEAK_LIMIT || s.getFluidState().is(Fluids.LAVA)))
                    hasBright = true;
                else if (!hasWeak && !hasBright && sec.maybeHas(s -> s.getLightEmission() > LIMIT))
                    hasWeak = true;
            }
        }
        Heat heat = null;
        if (hasBright) {
            heat = new Heat(sections);
            heat.propagate();
        }
        var p = new BlockPos.MutableBlockPos();
        var below = new BlockPos.MutableBlockPos();
        var section = chunk.getSection(sectionIndex);
        for (int dy = 0; dy < 16; dy++) for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
            var block = section.getBlockState(dx, dy, dz);
            if (!block.is(Blocks.ICICLE)) continue;
            p.set(x0 + dx, y0 + dy, z0 + dz);
            boolean hot = light.applyAsInt(p) > LIMIT
                    || (heat != null && heat.hot(dx, dy, dz))
                    || (heat == null && hasWeak && weakHot(sections, dx, dy, dz))
                    || melts(chunk.getBlockState(below.setWithOffset(p, 0, -1, 0)))
                    || melts(chunk.getBlockState(below.setWithOffset(p, 0, -2, 0)));
            if (!hot) continue;
            removeChain(chunk, p, block);
        }
    }

    /** Fast local 3-block check for weak emitters (light 5..7, e.g. glow_lichen=7 or amethyst_cluster=5), respecting
     * opaque face occlusion so an emitter behind a stone wall does not melt an icicle. */
    private static boolean weakHot(LevelChunkSection[] sections, int dx, int dy, int dz) {
        final int r = WEAK_LIMIT - LIMIT - 1; // 2 blocks for light=7 (7 - 2 = 5 > 4; at dist 3, 7 - 3 = 4 <= 4!)
        // Check quick 3x3x3 box of radius 2 for any emitter; if found, run tiny local BFS from those emitters only.
        boolean found = false;
        for (int oy = -r; oy <= r && !found; oy++)
            for (int oz = -r; oz <= r && !found; oz++)
                for (int ox = -r; ox <= r && !found; ox++) {
                    int dist = Math.abs(ox) + Math.abs(oy) + Math.abs(oz);
                    if (dist == 0 || dist > r) continue;
                    var s = sectionAt(sections, dx + ox, dy + oy, dz + oz);
                    if (s != null && s.getLightEmission() - dist > LIMIT) found = true;
                }
        if (!found) return false;
        // Exact local 5x5x5 light propagation around (dx, dy, dz) respecting LightEngine face occlusion.
        byte[] val = new byte[125]; // [-2..2]^3
        int[] q = new int[125];
        int head = 0, tail = 0;
        for (int oy = -r; oy <= r; oy++) for (int oz = -r; oz <= r; oz++) for (int ox = -r; ox <= r; ox++) {
            var s = sectionAt(sections, dx + ox, dy + oy, dz + oz);
            if (s == null) continue;
            int e = s.getLightEmission();
            if (e > LIMIT + Math.abs(ox) + Math.abs(oy) + Math.abs(oz)) {
                int idx = ((oy + 2) * 5 + (oz + 2)) * 5 + (ox + 2);
                val[idx] = (byte) e;
                q[tail++] = idx;
            }
        }
        while (head < tail) {
            int i = q[head++];
            int b = val[i];
            if (b <= LIMIT + 1) continue;
            int ox = i % 5 - 2, oz = (i / 5) % 5 - 2, oy = i / 25 - 2;
            var from = sectionAt(sections, dx + ox, dy + oy, dz + oz);
            for (Direction d : DIRECTIONS) {
                int nx = ox + d.getStepX(), ny = oy + d.getStepY(), nz = oz + d.getStepZ();
                if (nx < -2 || nx > 2 || ny < -2 || ny > 2 || nz < -2 || nz > 2) continue;
                int ni = ((ny + 2) * 5 + (nz + 2)) * 5 + (nx + 2);
                if (val[ni] >= b - 1) continue;
                var to = sectionAt(sections, dx + nx, dy + ny, dz + nz);
                if (to == null) continue;
                int out = b - LightEngine.getLightDampeningInto(from, to, d, Math.max(1, to.getLightDampening()));
                if (out > LIMIT && out > val[ni]) {
                    if (nx == 0 && ny == 0 && nz == 0) return true;
                    val[ni] = (byte) out;
                    q[tail++] = ni;
                }
            }
        }
        return val[62] > LIMIT;
    }

    private static BlockState sectionAt(LevelChunkSection[] sections, int dx, int dy, int dz) {
        var sec = sections[((dy >> 4) + 1) * 9 + ((dz >> 4) + 1) * 3 + (dx >> 4) + 1];
        return sec == null ? null : sec.getBlockState(dx & 15, dy & 15, dz & 15);
    }

    private static boolean melts(BlockState b) {
        return b.is(Blocks.MAGMA_BLOCK) || b.is(BlockTags.MELTS_ICICLE_ABOVE);
    }

    private static void removeChain(ChunkAccess chunk, BlockPos.MutableBlockPos p, BlockState icicle) {
        var direction = icicle.getValue(BlockStateProperties.VERTICAL_DIRECTION);
        int x = p.getX(), y = p.getY(), z = p.getZ();
        while (y > chunk.getMinY() && sameChain(chunk.getBlockState(p.set(x, y - 1, z)), direction)) y--;
        for (; y <= chunk.getMaxY(); y++) {
            var b = chunk.getBlockState(p.set(x, y, z));
            if (!sameChain(b, direction)) break;
            chunk.setBlockState(p, b.getFluidState().isEmpty() ? Blocks.CAVE_AIR.defaultBlockState() : b.getFluidState().createLegacyBlock(), 2);
        }
    }

    private static boolean sameChain(BlockState b, Direction direction) {
        return b.is(Blocks.ICICLE) && b.getValue(BlockStateProperties.VERTICAL_DIRECTION) == direction;
    }

    /** Full local light propagation used ONLY when a bright emitter (light > 7 or lava) exists in the 27-section neighbourhood. */
    private static final class Heat {
        final LevelChunkSection[] sections;
        byte[] values;
        IntArrayList[] queues;

        Heat(LevelChunkSection[] sections) { this.sections = sections; }

        boolean hot(int x, int y, int z) {
            return values != null && values[index(x + REACH, y + REACH, z + REACH)] > LIMIT;
        }

        void propagate() {
            for (int k = 0; k < 27; k++) {
                var section = sections[k];
                if (section == null || !section.maybeHas(s -> s.getLightEmission() > LIMIT)) continue;
                int sx = (k % 3 - 1) * 16, sz = (k / 3 % 3 - 1) * 16, sy = (k / 9 - 1) * 16;
                for (int y = Math.max(-REACH, sy); y <= Math.min(15 + REACH, sy + 15); y++)
                    for (int z = Math.max(-REACH, sz); z <= Math.min(15 + REACH, sz + 15); z++)
                        for (int x = Math.max(-REACH, sx); x <= Math.min(15 + REACH, sx + 15); x++) {
                            int emission = section.getBlockState(x & 15, y & 15, z & 15).getLightEmission();
                            if (emission <= LIMIT + distance(x) + distance(y) + distance(z)) continue;
                            offer(index(x + REACH, y + REACH, z + REACH), emission);
                        }
            }
            if (values == null) return;
            for (int brightness = 15; brightness > LIMIT + 1; brightness--) {
                var queue = queues[brightness];
                if (queue == null) continue;
                for (int j = 0; j < queue.size(); j++) {
                    int i = queue.getInt(j);
                    if (values[i] != brightness) continue;
                    int x = i % SIDE, z = i / SIDE % SIDE, y = i / (SIDE * SIDE);
                    var from = at(x, y, z);
                    for (Direction d : DIRECTIONS) {
                        int nx = x + d.getStepX(), ny = y + d.getStepY(), nz = z + d.getStepZ();
                        if (nx < 0 || ny < 0 || nz < 0 || nx >= SIDE || ny >= SIDE || nz >= SIDE) continue;
                        if (brightness - 1 <= LIMIT + distance(nx - REACH) + distance(ny - REACH) + distance(nz - REACH)) continue;
                        int next = index(nx, ny, nz);
                        if (values[next] >= brightness - 1) continue;
                        var to = at(nx, ny, nz);
                        if (to == null) continue;
                        int out = brightness - LightEngine.getLightDampeningInto(from, to, d, Math.max(1, to.getLightDampening()));
                        if (out > LIMIT && out > values[next]) offer(next, out);
                    }
                }
            }
        }

        private static int distance(int a) { return Math.max(0, Math.max(-a, a - 15)); }
        private static int index(int x, int y, int z) { return (y * SIDE + z) * SIDE + x; }

        private BlockState at(int x, int y, int z) {
            return sectionAt(sections, x - REACH, y - REACH, z - REACH);
        }

        private void offer(int i, int brightness) {
            if (values == null) { values = new byte[SIDE * SIDE * SIDE]; queues = new IntArrayList[16]; }
            values[i] = (byte) brightness;
            if (queues[brightness] == null) queues[brightness] = new IntArrayList();
            queues[brightness].add(i);
        }
    }
}
