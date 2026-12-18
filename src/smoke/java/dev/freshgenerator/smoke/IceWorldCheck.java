package dev.freshgenerator.smoke;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import dev.freshgenerator.hydrology.HydrologyDensity;
import dev.freshgenerator.landform.LandformDensity;
import dev.freshgenerator.underground.CaveBiomes;
import dev.freshgenerator.underground.IceLavaCraters;
import dev.freshgenerator.underground.IceSprings;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Live checks on stored FULL chunks and on the same chunks after 100 dedicated server ticks. */
final class IceWorldCheck {
    private final ServerLevel level;
    private final NoiseBasedChunkGenerator generator;
    private final JsonObject report;
    private final Set<ChunkPos> chunks = new LinkedHashSet<>();
    private IceLavaCraters.Crater crater;
    private int originalLava;

    IceWorldCheck(ServerLevel level, NoiseBasedChunkGenerator generator, JsonObject report) {
        this.level = level;
        this.generator = generator;
        this.report = report;
    }

    void addSite(BlockPos p) {
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
            chunks.add(new ChunkPos((p.getX() >> 4) + dx, (p.getZ() >> 4) + dz));
    }

    void begin() {
        System.out.println("VERIFY_264_CRATER_SEARCH");
        crater = findCrater();
        System.out.println("VERIFY_264_CRATER " + crater);
        addSite(new BlockPos(crater.x(), crater.y(), crater.z()));
        // A native ice spike at this height was lit above its survival threshold after neighbouring features ran.
        if (level.getSeed() == 42) chunks.add(new ChunkPos(-1173 >> 4, -1124 >> 4));
        for (ChunkPos chunk : chunks) level.setChunkForced(chunk.x(), chunk.z(), true);
        report.addProperty("geothermal_crater", crater.toString());
        originalLava = checkCrater();
        inspect("before_ticks");
    }

    void finish() {
        inspect("after_100_ticks");
        if (checkCrater() != originalLava) throw new AssertionError("Crater lava footprint changed during 100 ticks");
        report.addProperty("crater_lava_blocks", originalLava);
        for (ChunkPos chunk : chunks) level.setChunkForced(chunk.x(), chunk.z(), false);
    }

    private IceLavaCraters.Crater findCrater() {
        var state = level.getChunkSource().randomState();
        var settings = generator.generatorSettings().value();
        var land = LandformDensity.world(state, settings);
        var field = HydrologyDensity.field(state, settings);
        // Reproducible candidate windows from a seed-42 grid survey. Check both the current model
        // and the actual central fluid block, including the structure veto, before selecting any bowl.
        if (level.getSeed() == 42) {
            for (int[] site : new int[][]{{-17510, -414}, {14854, -18298}, {11374, 18498}}) {
                for (var c : IceLavaCraters.inBounds(state, generator, field, land, site[0],site[1],site[0],site[1])) {
                    if (c.x() != site[0] || c.z() != site[1]) continue;
                    if (level.getBlockState(new BlockPos(c.x(), c.y(), c.z())).is(Blocks.LAVA)) return c;
                }
            }
        }
        var first = chunks.iterator().next();
        int cell = 352, ci = Math.floorDiv(first.x() * 16, cell), cj = Math.floorDiv(first.z() * 16, cell);
        for (int r = 0; r <= 40; r++) for (int i = -r; i <= r; i++) for (int j = -r; j <= r; j++) {
            if (Math.max(Math.abs(i), Math.abs(j)) != r) continue;
            int x = (ci + i) * cell, z = (cj + j) * cell;
            for (var c : IceLavaCraters.inBounds(state, generator, field, land, x, z, x+cell-1, z+cell-1)) {
                if (Math.floorDiv(c.x(), cell) != ci+i || Math.floorDiv(c.z(), cell) != cj+j) continue;
                level.getChunk(c.x() >> 4, c.z() >> 4);
                if (level.getBlockState(new BlockPos(c.x(), c.y(), c.z())).is(Blocks.LAVA)) return c;
            }
        }
        throw new AssertionError("No generated geothermal lake in 81 x 81 grid cells");
    }

    private int checkCrater() {
        int n = 0;
        var p = new BlockPos.MutableBlockPos();
        for (int dx = -20; dx <= 20; dx++) for (int dz = -20; dz <= 20; dz++) for (int dy = -17; dy <= 15; dy++) {
            int x = crater.x()+dx, y = crater.y()+dy, z = crater.z()+dz;
            if (!crater.containsThermal(x,y,z)) continue;
            var b = level.getBlockState(p.set(x,y,z));
            if (IceSprings.frozen(b) || b.getFluidState().is(FluidTags.WATER))
                throw new AssertionError("Cold block in crater halo at " + p + ": " + b);
            if (b.getFluidState().is(FluidTags.LAVA)) {
                if (y > crater.y() || Math.hypot(dx,dz) > crater.rPool())
                    throw new AssertionError("Lava outside sealed pool at " + p);
                n++;
            }
        }
        if (n == 0) throw new AssertionError("Dry geothermal pool " + crater);
        return n;
    }

    private void inspect(String name) {
        Map<String,Integer> upper = new TreeMap<>(), lower = new TreeMap<>();
        int stacked = 0, lava = 0;
        var p = new BlockPos.MutableBlockPos();
        var other = new BlockPos.MutableBlockPos();
        for (var pos : chunks) {
            var chunk = level.getChunk(pos.x(), pos.z());
            for (int x = pos.x()*16; x < pos.x()*16+16; x++) for (int z = pos.z()*16; z < pos.z()*16+16; z++) {
                boolean lowerAtDepth = false, hasStack = false;
                for (int y = level.getMinY(); y < 313; y++) {
                    var b = chunk.getBiome(x, y, z);
                    boolean up = b.is(CaveBiomes.LEGACY_ICE_CAVES), down = b.is(CaveBiomes.ICE_CAVES);
                    if (!up && !down) continue;
                    if (down && y <= -40 && y >= -64) lowerAtDepth = true;
                    if (up && lowerAtDepth) hasStack = true;
                    var block = chunk.getBlockState(p.set(x,y,z));
                    if (IceSprings.frozen(block) || block.is(Blocks.CALCITE)) {
                        String blockName = BuiltInRegistries.BLOCK.getKey(block.getBlock()).getPath();
                        (up ? upper : lower).merge(blockName, 1, Integer::sum);
                    }
                    if (block.is(Blocks.ICICLE) && level.getBrightness(LightLayer.BLOCK, p) > 4)
                        throw new AssertionError("Unstable icicle at " + p + " light " + level.getBrightness(LightLayer.BLOCK, p));
                    if (!block.getFluidState().is(FluidTags.LAVA)) continue;
                    lava++;
                    for (int a = -4; a <= 4; a++) for (int d = -4; d <= 4; d++) for (int e = -4; e <= 4; e++)
                        if (a*a+d*d+e*e <= 16 && IceSprings.frozen(level.getBlockState(other.set(x+a,y+d,z+e))))
                            throw new AssertionError("Frozen material " + other + " next to lava " + p);
                }
                if (hasStack && chunk.getBiome(x,-95,z).is(CaveBiomes.MAGMA_CAVES)) stacked++;
            }
        }
        if (stacked == 0) throw new AssertionError("No column shows upper ice over deep ice at -40..-64 over magma at -95");
        for (var counts : java.util.List.of(upper, lower)) {
            if (!counts.containsKey("icicle") && !counts.containsKey("brittle_ice") && !counts.containsKey("ice_crystal"))
                throw new AssertionError("No vanilla ice block within this tier: " + counts);
        }
        JsonObject result = new JsonObject();
        result.add("upper_blocks", new Gson().toJsonTree(upper));
        result.add("lower_blocks", new Gson().toJsonTree(lower));
        result.addProperty("sampled_full_chunks", chunks.size());
        result.addProperty("vertically_ordered_columns", stacked);
        result.addProperty("ice_biome_lava_blocks_checked", lava);
        report.add(name, result);
    }
}
