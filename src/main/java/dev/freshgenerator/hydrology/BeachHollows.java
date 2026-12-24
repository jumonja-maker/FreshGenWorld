package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.LandBiomeRules;
import dev.freshgenerator.core.Landforms;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroModel;
import dev.freshgenerator.landform.IslandBiomes;
import dev.freshgenerator.landform.LandformDensity;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;

import java.util.Set;

/** Level small, sealed sea-fill depressions before aquatic plants are placed. */
public final class BeachHollows {
    private static final int SEA = HydroModel.SEA_WATER, DEPTH = 3, AREA = 64;
    private enum Pocket {
        SAND(AREA, DEPTH, 2), TURF(4, .125, 1), BACKSHORE(32, 1, 1), BASIN(192, 12, 3),
        MARGIN(AREA, 2, 1), BAR(20 * 20, .25, 1);
        final int area, rim;
        final double depth;
        Pocket(int area, double depth, int rim) {
            this.area = area;
            this.depth = depth;
            this.rim = rim;
        }
    }
    private final long[] queue;
    private final LongOpenHashSet seen;
    BeachHollows() { this(AREA); }
    private BeachHollows(int size) {
        queue = new long[size];
        seen = new LongOpenHashSet(size * 2);
    }
    public static BeachHollows basinSearch() { return new BeachHollows(Pocket.BASIN.area); }
    static BeachHollows marginSearch() { return new BeachHollows(Pocket.BAR.area); }
    private final boolean[] checked = new boolean[256];
    private final HydroField.Column column = new HydroField.Column();
    private int count;

    public static void apply(ChunkAccess chunk, RandomState state, NoiseGeneratorSettings settings,
                             Set<Holder<Biome>> biomes) {
        if (settings.seaLevel() != SEA + 1) return;
        boolean beach = false, dry = false;
        for (var biome : biomes) {
            beach |= biome.is(Biomes.BEACH);
            dry |= dryGround(biome);
        }
        if (!beach && !dry) return;
        var field = HydrologyDensity.field(state, settings);
        if (field == null) return;
        if (beach) scan(chunk, field);
        levelDryGround(chunk, field, state, settings);
    }

    // At a forest edge the same pocket can have both sand and soil on its floor.
    // Only a rounding depression on a sand bar may exceed the small pocket limit.
    boolean margin(HydroField field, int x, int z) {
        return closed(field, x, z, Pocket.MARGIN)
                || count == AREA && closed(field, x, z, Pocket.BAR);
    }

    // Resolve the complete footprint, even if the local chunk lies entirely on
    // the ocean or forest side. No neighbour's partially generated blocks enter
    // the decision. Stone shores and inland hollows are not beach depressions.
    private boolean sandyMargin(HydroField field, RandomState state, NoiseGeneratorSettings settings,
                                BiomeSource source) {
        var world = LandformDensity.world(state, settings);
        if (world == null) return false;
        var islands = IslandBiomes.of(state, world, source, settings);
        var coast = CoastBiomes.of(state, settings, source, field);
        var raw = source.createCachingResolver(state);
        var terrain = field.model().terrain();
        boolean beach = false;
        seen.clear();
        for (int j = 0; j < count; j++) {
            int x = BlockPos.getX(queue[j]), z = BlockPos.getZ(queue[j]);
            if (world.ponorNear(x, z, HydroAquifer.PONOR_NEAR) != null) return false;
            int qx = x >> 2, qz = z >> 2;
            if (!seen.add(BlockPos.asLong(qx, 0, qz))) continue;
            double base = terrain.at((qx << 2) + 2, (qz << 2) + 2);
            var biome = HydroBiomes.landAbove(raw, qx, SEA >> 2, qz, base, false, islands, coast);
            if (biome.is(Biomes.BEACH)) beach = true;
            else if (!biome.is(BiomeTags.IS_OCEAN) && !(count <= AREA && biome.is(Biomes.FOREST))) return false;
        }
        return beach;
    }

    // By LOCAL_MODIFICATIONS the native bed and the earlier sand pass are
    // complete. Work from actual water and substrate, before aquatic plants.
    public static boolean levelMargin(WorldGenLevel level, int x0, int z0, HydroField field, RandomState state,
                                      NoiseGeneratorSettings settings, BiomeSource source) {
        if (settings.seaLevel() != SEA + 1) return false;
        var chunk = level.getChunk(x0 >> 4, z0 >> 4);
        if (!chunk.getSection(chunk.getSectionIndex(SEA)).getBiomes().maybeHas(b ->
                b.is(Biomes.BEACH) || b.is(Biomes.FOREST) || b.is(BiomeTags.IS_OCEAN))) return false;
        boolean changed = false;
        var pos = new BlockPos.MutableBlockPos();
        BeachHollows search = null;
        for (int i = 0; i < 256; i++) {
            if (search != null && search.checked[i]) continue;
            int x = x0 + (i & 15), z = z0 + (i >> 4);
            if (!chunk.getBlockState(pos.set(x, SEA, z)).is(Blocks.WATER)
                    || chunk.getBlockState(pos.set(x, SEA - 2, z)).is(Blocks.WATER)
                    || !chunk.getBlockState(pos.set(x, SEA + 1, z)).isAir()) continue;
            if (search == null) search = marginSearch();
            boolean closed = search.margin(field, x, z);
            boolean fill = closed && search.sandyMargin(field, state, settings, source);
            for (int j = 0; j < search.count; j++) {
                int px = BlockPos.getX(search.queue[j]), pz = BlockPos.getZ(search.queue[j]);
                if ((px >> 4) != (x0 >> 4) || (pz >> 4) != (z0 >> 4)) continue;
                search.checked[(pz - z0) * 16 + px - x0] = true;
                if (!fill) continue;
                int bottom = search.marginFloor(chunk, pos, px, pz);
                if (bottom == SEA) continue;
                boolean turf = chunk.getBlockState(pos.set(px, bottom, pz)).is(Blocks.DIRT);
                for (int y = bottom + 1; y <= SEA; y++) {
                    var block = turf ? (y == SEA ? Blocks.GRASS_BLOCK : Blocks.DIRT) : Blocks.SAND;
                    changed |= level.setBlock(pos.set(px, y, pz), block.defaultBlockState(), 2);
                }
            }
        }
        return changed;
    }

    private int marginFloor(ChunkAccess chunk, BlockPos.MutableBlockPos pos, int x, int z) {
        if (!chunk.getBlockState(pos.set(x, SEA + 1, z)).isAir()) return SEA;
        int y = SEA;
        while (y >= SEA - 1) {
            var cell = chunk.getBlockState(pos.set(x, y, z));
            if (!cell.is(Blocks.WATER) || !cell.getFluidState().isSource()) break;
            y--;
        }
        if (y == SEA || count > AREA && y != SEA - 1) return SEA;
        var bed = chunk.getBlockState(pos.set(x, y, z));
        if (!bed.is(Blocks.SAND) && !(count <= AREA && bed.is(Blocks.DIRT))) return SEA;
        return chunk.getBlockState(pos.set(x, y - 1, z)).isSolidRender() ? y : SEA;
    }

    private static boolean dryGround(Holder<Biome> biome) {
        return biome.is(Biomes.SAVANNA) || biome.unwrapKey()
                .map(k -> LandBiomeRules.DRY_WOODLAND.equals(k.identifier().toString())).orElse(false);
    }

    // At a shallow minimum just below Y62, rounding can leave isolated sources.
    // Inland turf still requires a complete dirt floor inside this chunk.
    private static void levelDryGround(ChunkAccess chunk, HydroField field, RandomState state,
                                       NoiseGeneratorSettings settings) {
        int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ();
        var pos = new BlockPos.MutableBlockPos();
        BeachHollows search = null;
        LandformDensity.World world = null;
        for (int i = 0; i < 256; i++) {
            int x = x0 + (i & 15), z = z0 + (i >> 4);
            if (!soilCell(chunk, pos, x, z, true)) continue;
            if (search == null) {
                world = LandformDensity.world(state, settings);
                if (world == null) return;
                search = new BeachHollows();
            }
            // Sand and soil can share the same one-block-deep backshore pocket.
            // Trace the immutable outline across chunk boundaries, but only
            // write supported turf in the current chunk.
            if (search.backshore(field, x, z)) {
                for (int j = 0; j < search.count; j++) {
                    int px = BlockPos.getX(search.queue[j]), pz = BlockPos.getZ(search.queue[j]);
                    if ((px >> 4) != (x0 >> 4) || (pz >> 4) != (z0 >> 4)
                            || !soilCell(chunk, pos, px, pz, true)
                            || world.ponorNear(px, pz, HydroAquifer.PONOR_NEAR) != null) continue;
                    var top = chunk.getBiome(px, SEA, pz).is(Biomes.BEACH) ? Blocks.SAND : Blocks.GRASS_BLOCK;
                    chunk.setBlockState(pos.set(search.queue[j]), top.defaultBlockState());
                }
                continue;
            }
            if (!search.closed(field, x, z, true)) continue;
            boolean valid = true;
            for (int j = 0; j < search.count; j++) {
                int px = BlockPos.getX(search.queue[j]), pz = BlockPos.getZ(search.queue[j]);
                if ((px >> 4) != (x0 >> 4) || (pz >> 4) != (z0 >> 4)
                        || !soilCell(chunk, pos, px, pz, false) || world.karst(px, pz) >= Landforms.KARST) {
                    valid = false;
                    break;
                }
            }
            if (!valid) continue;
            for (int j = 0; j < search.count; j++)
                chunk.setBlockState(pos.set(search.queue[j]), Blocks.GRASS_BLOCK.defaultBlockState());
        }
    }

    // The reach grid is coarser than a pocket and can divide one at a chunk
    // edge. Choose the coastal rule for the entire outline, from either side.
    boolean backshore(HydroField field, int x, int z) {
        if (!closed(field, x, z, Pocket.BACKSHORE)) return false;
        var inputs = field.model().terrain().inputs();
        for (int j = 0; j < count; j++)
            if (inputs.coastalBank(BlockPos.getX(queue[j]), BlockPos.getZ(queue[j]))) return true;
        return false;
    }

    private static boolean soilCell(ChunkAccess chunk, BlockPos.MutableBlockPos pos, int x, int z, boolean shore) {
        if (chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x & 15, z & 15) != SEA) return false;
        var water = chunk.getBlockState(pos.set(x, SEA, z));
        if (!water.is(Blocks.WATER) || !water.getFluidState().isSource()
                || !chunk.getBlockState(pos.set(x, SEA - 1, z)).is(Blocks.DIRT)) return false;
        var support = chunk.getBlockState(pos.set(x, SEA - 2, z));
        if (!support.is(Blocks.DIRT) && !(shore && support.is(Blocks.SAND))) return false;
        var biome = chunk.getBiome(x, SEA, z);
        return dryGround(biome) || shore && biome.is(Biomes.BEACH);
    }

    private static void scan(ChunkAccess chunk, HydroField field) {
        int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ();
        var pos = new BlockPos.MutableBlockPos();
        BeachHollows search = null;
        for (int i = 0; i < 256; i++) {
            if (search != null && search.checked[i]) continue;
            int x = x0 + (i & 15), z = z0 + (i >> 4);
            if (floor(chunk, pos, x, z) == SEA) continue;
            if (search == null) search = new BeachHollows();
            boolean closed = search.closed(field, x, z);
            for (int j = 0; j < search.count; j++) {
                int px = BlockPos.getX(search.queue[j]), pz = BlockPos.getZ(search.queue[j]);
                if ((px >> 4) != (x0 >> 4) || (pz >> 4) != (z0 >> 4)) continue;
                search.checked[(pz - z0) * 16 + px - x0] = true;
                if (!closed) continue;
                int bottom = floor(chunk, pos, px, pz);
                for (int y = bottom + 1; y <= SEA; y++)
                    chunk.setBlockState(pos.set(px, y, pz), Blocks.SAND.defaultBlockState());
            }
        }
    }

    private static int floor(ChunkAccess chunk, BlockPos.MutableBlockPos pos, int x, int z) {
        for (int y = SEA; y >= SEA - DEPTH; y--) {
            var block = chunk.getBlockState(pos.set(x, y, z));
            if (block.is(Blocks.SAND) || block.is(Blocks.GRAVEL))
                return y < SEA && chunk.getBlockState(pos.set(x, SEA + 1, z)).isAir() ? y : SEA;
            if (!block.is(Blocks.WATER) || !block.getFluidState().isSource()) break;
        }
        return SEA;
    }

    // Trace the immutable sea-level contour across chunk borders. Never read a neighbour's
    // partially decorated blocks. An open channel, deep water or a larger basin vetoes the fill.
    boolean closed(HydroField field, int x, int z) {
        return closed(field, x, z, false);
    }

    boolean closed(HydroField field, int x, int z, boolean dry) {
        return closed(field, x, z, dry ? Pocket.TURF : Pocket.SAND);
    }

    // Called only for a native pressure barrier or dry cell above the predicted
    // floor. Memoise the last connected component for this noise chunk.
    private boolean fill;
    public boolean enclosedSurface(HydroField field, int x, int z) {
        long key = BlockPos.asLong(x, SEA, z);
        for (int j = 0; j < count; j++) if (queue[j] == key) return fill;
        fill = closed(field, x, z, Pocket.BASIN);
        return fill;
    }

    private boolean closed(HydroField field, int x, int z, Pocket type) {
        seen.clear();
        count = 0;
        if (!visit(field, x, z, type) || count == 0) return false;
        for (int i = 0; i < count; i++) {
            int px = BlockPos.getX(queue[i]), pz = BlockPos.getZ(queue[i]);
            if (!visit(field, px + 1, pz, type) || !visit(field, px - 1, pz, type)
                    || !visit(field, px, pz + 1, type) || !visit(field, px, pz - 1, type)) return false;
        }
        return true;
    }

    private boolean visit(HydroField field, int x, int z, Pocket type) {
        long key = BlockPos.asLong(x, SEA, z);
        if (!seen.add(key)) return true;
        field.column(x, z, column);
        if (column.kind != HydroField.NONE || column.seaFree || column.wetDistance <= 2) return false;
        if (type != Pocket.SAND && (column.playa != HydroModel.NO_WATER || column.hold != HydroModel.NO_WATER)) return false;
        if ((type == Pocket.BASIN || type == Pocket.BACKSHORE || type == Pocket.MARGIN || type == Pocket.BAR)
                && column.wetDistance <= 6) return false;
        if (column.terrain > SEA) return column.terrain <= SEA + type.rim;
        if (count == type.area || (type == Pocket.TURF ? column.terrain < SEA - type.depth
                : column.terrain <= SEA - type.depth)) return false;
        queue[count++] = key;
        return true;
    }
}
