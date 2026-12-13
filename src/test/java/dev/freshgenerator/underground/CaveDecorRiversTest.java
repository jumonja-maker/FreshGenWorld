package dev.freshgenerator.underground;

import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroInputs;
import dev.freshgenerator.core.hydro.HydroModel;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluids;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Regression tests for karst underground rivers (CaveDecor.rivers):
 * <ul>
 * <li>Chunk-order independence across chunk borders (even when water table steps by 1 block, a deep pit opens, or a
 *     neighbour already placed moss/carpets inside CaveVoids).</li>
 * <li>Zero floating vertical water walls: no river water block ever faces air horizontally or below, anywhere across
 *     chunk borders or interior steps.</li>
 * <li>Zero floating rim blocks: every travertine/rock rim rests solidly on rock down to the cave floor, and no orphan
 *     rim blocks are placed without interior water behind them.</li>
 * <li>Structure clearance and post-noise carved air (dungeons/geodes) stay dry and watertight.</li>
 * </ul> */
class CaveDecorRiversTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    static final int MIN_Y = -112, HEIGHT = 432, SEED = 42;

    /** Temperate upland plateau where UnderLayers.table() sits near TABLE_MAIN (-28) and varies gently across Z,
     * with a karst spot found automatically for SEED. */
    record Upland() implements HydroInputs {
        public double height(int x, int z) { return x < -2000 || x > 4000 ? 40 : 145.0; }
        public double continents(int x, int z) { return x < -2000 || x > 4000 ? -0.6 : 0.4; }
        public double temperature(int x, int z) { return 0.1; }
        public double moisture(int x, int z) { return 0.2; }
        public double erosion(int x, int z) { return 0.1; }
    }

    private static final HydroField FIELD = new HydroField(new HydroModel(new Upland(), SEED));

    /** Finds a chunk origin (x0, z0) deep inside the test UnderLayers' karst region where table() crosses an integer
     * step inside chunk (cx+1, cz) or (cx, cz+1), reproducing the exact geometry of saves/0.9.8 (-78, -27, -1121). */
    private static int[] findKarstStepChunk(UnderLayers layers) {
        var terrain = FIELD.model().terrain();
        for (int cz = -40; cz <= 40; cz++) {
            for (int cx = -40; cx <= 40; cx++) {
                int x0 = cx << 4, z0 = cz << 4;
                if (layers.karst(x0 + 8, z0 + 8) < UnderLayers.KARST + 0.08) continue;
                if (layers.karst(x0 + 24, z0 + 8) < UnderLayers.KARST + 0.08) continue;
                if (layers.quiet(x0 + 8, z0 + 8, 0, false) > 0.35 || layers.quiet(x0 + 24, z0 + 8, 0, false) > 0.35) continue;
                int wA = (int) Math.floor(layers.table(terrain, x0 + 4, z0 + 8));
                int wB = (int) Math.floor(layers.table(terrain, x0 + 28, z0 + 8));
                if (wA != wB) return new int[]{cx, cz, Math.min(wA, wB), Math.max(wA, wB)};
            }
        }
        // Fallback: any deep karst chunk pair (we can still test pit/step/structure boundaries).
        for (int cz = -40; cz <= 40; cz++) {
            for (int cx = -40; cx <= 40; cx++) {
                int x0 = cx << 4, z0 = cz << 4;
                if (layers.karst(x0 + 8, z0 + 8) > UnderLayers.KARST + 0.08
                        && layers.karst(x0 + 24, z0 + 8) > UnderLayers.KARST + 0.08
                        && layers.quiet(x0 + 8, z0 + 8, 0, false) < 0.35
                        && layers.quiet(x0 + 24, z0 + 8, 0, false) < 0.35) {
                    int w = (int) Math.floor(layers.table(terrain, x0 + 8, z0 + 8));
                    return new int[]{cx, cz, w, w};
                }
            }
        }
        throw new AssertionError("No deep karst chunk found in test search window");
    }

    @FunctionalInterface interface CaveShape { boolean open(int x, int y, int z); }

    static final class World {
        final CaveShape shape;
        final Map<BlockPos, BlockState> changed = new HashMap<>();
        final Map<BlockPos, BlockState> extra = new HashMap<>();

        World(CaveShape shape) { this.shape = shape; }

        BlockState get(BlockPos p) {
            BlockState s = changed.get(p);
            if (s != null) return s;
            s = extra.get(p);
            if (s != null) return s;
            if (p.getY() < MIN_Y) return Blocks.BEDROCK.defaultBlockState();
            return shape.open(p.getX(), p.getY(), p.getZ()) ? Blocks.AIR.defaultBlockState() : Blocks.DEEPSLATE.defaultBlockState();
        }

        @SuppressWarnings("unchecked")
        WorldGenLevel level() {
            Holder<Biome> plain = (Holder<Biome>) (Holder<?>) Holder.direct("plain");
            return (WorldGenLevel) Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(), new Class<?>[]{WorldGenLevel.class}, (proxy, method, args) -> {
                switch (method.getName()) {
                    case "getBlockState": return get((BlockPos) args[0]);
                    case "setBlock": changed.put(((BlockPos) args[0]).immutable(), (BlockState) args[1]); return true;
                    case "getBiome":
                    case "getNoiseBiome": return plain;
                    case "getMinY": return MIN_Y;
                    case "getHeight": return HEIGHT;
                    default: throw new AssertionError("Unexpected world query: " + method.getName());
                }
            });
        }

        CaveVoids.Snap voids(int cx, int cz) {
            long[][] open = new long[HEIGHT >> 4][];
            for (int s = 0; s < open.length; s++) {
                long[] bits = new long[64];
                boolean any = false;
                for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                    if (shape.open((cx << 4) + x, MIN_Y + (s << 4) + y, (cz << 4) + z)) {
                        int i = y << 8 | z << 4 | x;
                        bits[i >> 6] |= 1L << (i & 63);
                        any = true;
                    }
                }
                open[s] = any ? bits : null;
            }
            return new CaveVoids.Snap(MIN_Y, open);
        }
    }

    private static boolean isWater(BlockState s) { return s.getFluidState().is(Fluids.WATER); }

    private static void assertWatertightAndSupported(World w, int x0, int x1, int z0, int z1, int yMin, int yMax) {
        int waterCount = 0;
        for (int z = z0; z <= z1; z++) for (int x = x0; x <= x1; x++) for (int y = yMin; y <= yMax; y++) {
            BlockPos p = new BlockPos(x, y, z);
            BlockState s = w.get(p);
            if (isWater(s)) {
                waterCount++;
                // Below must not be air
                assertFalse(w.get(p.below()).isAir(), "Water over air at " + p);
                // Horizontal face neighbours must not be air
                for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    BlockPos nb = p.offset(d[0], 0, d[1]);
                    BlockState ns = w.get(nb);
                    assertFalse(ns.isAir(), "Water at " + p + " faces air at " + nb);
                }
            } else if (!s.isAir() && w.changed.containsKey(p)) {
                // Any placed rim rock must rest on a solid non-water non-air block below.
                BlockState below = w.get(p.below());
                assertFalse(below.isAir() || isWater(below), "Floating rim block " + s + " at " + p + " over " + below);
            }
        }
        assertTrue(waterCount > 0, "Expected karst river water to be placed");
    }

    @Test void chunkBorderOrderIndependentAcrossTableStepAndDeepPit() {
        UnderLayers layers = UnderLayers.of(SEED, null);
        int[] spot = findKarstStepChunk(layers);
        int cx = spot[0], cz = spot[1], yLow = spot[2], yHigh = spot[3];
        int x0 = cx << 4, z0 = cz << 4;
        // Wide horizontal cave gallery spanning 4 chunks (cx-1..cx+2) with floor at yLow - 2,
        // plus a deep vertical shaft dropping 20 blocks inside chunk (cx+1) at x = x0 + 25..29, z = z0 + 6..10.
        CaveShape shape = (x, y, z) -> {
            if (y > 140) return true;
            if (x < x0 - 14 || x > x0 + 45 || z < z0 + 2 || z > z0 + 13) return false;
            boolean pit = x >= x0 + 25 && x <= x0 + 29 && z >= z0 + 6 && z <= z0 + 10;
            int floor = pit ? yLow - 22 : yLow - 2;
            return y > floor && y <= yHigh + 5;
        };

        World ab = new World(shape), ba = new World(shape);
        // Simulate chunk (cx+1) already having moss carpets on the cave floor before chunk (cx) runs in ba.
        for (int z = z0 + 3; z <= z0 + 12; z++)
            ba.extra.put(new BlockPos(x0 + 16, yLow - 1, z), Blocks.MOSS_CARPET.defaultBlockState());

        // Decorate (cx-1, cx, cx+1, cx+2) in forward vs reverse order.
        for (int c : new int[]{cx - 1, cx, cx + 1, cx + 2}) {
            CaveDecor.rivers(ab.level(), FIELD, null, layers, c << 4, z0, MIN_Y, SEED, List.of(), List.of(), ab::voids,
                    new BlockPos.MutableBlockPos(), new BlockPos.MutableBlockPos());
        }
        for (int c : new int[]{cx + 2, cx + 1, cx, cx - 1}) {
            CaveDecor.rivers(ba.level(), FIELD, null, layers, c << 4, z0, MIN_Y, SEED, List.of(), List.of(), ba::voids,
                    new BlockPos.MutableBlockPos(), new BlockPos.MutableBlockPos());
        }

        // Exact block-for-block equality in both orders across the decorated chunks!
        for (int z = z0; z < z0 + 16; z++) for (int x = x0 - 16; x < x0 + 48; x++) for (int y = yLow - 4; y <= yHigh + 2; y++) {
            BlockPos p = new BlockPos(x, y, z);
            assertEquals(ab.get(p), ba.get(p), "Order-dependent block at " + p);
        }

        // Zero water facing air (no chunk-border water walls, no leaks into the deep pit!) and zero floating rims.
        assertWatertightAndSupported(ab, x0 - 14, x0 + 45, z0 + 1, z0 + 14, yLow - 4, yHigh + 2);
        // Verify the deep pit itself stayed dry.
        for (int z = z0 + 6; z <= z0 + 10; z++) for (int x = x0 + 25; x <= x0 + 29; x++)
            assertFalse(isWater(ab.get(new BlockPos(x, yLow, z))), "Deep pit flooded at " + x + "," + z);
    }

    @Test void structureBoxAndPostNoiseCarvedAirStayWatertight() {
        UnderLayers layers = UnderLayers.of(SEED, null);
        int[] spot = findKarstStepChunk(layers);
        int cx = spot[0], cz = spot[1], yLow = spot[2], yHigh = spot[3];
        int x0 = cx << 4, z0 = cz << 4;
        CaveShape shape = (x, y, z) -> {
            if (y > 140) return true;
            if (x < x0 + 1 || x > x0 + 30 || z < z0 + 2 || z > z0 + 13) return false;
            return y > yLow - 2 && y <= yHigh + 5;
        };
        World w = new World(shape);
        // Post-noise dungeon/geode air carved into the rock wall at z = z0 + 1 (outside CaveVoids).
        for (int x = x0 + 12; x <= x0 + 19; x++)
            for (int y = yLow - 1; y <= yHigh; y++)
                w.extra.put(new BlockPos(x, y, z0 + 1), Blocks.AIR.defaultBlockState());
        // Mineshaft corridor bounding box crossing the chunk border x = x0 + 15..16.
        BoundingBox mineshaft = new BoundingBox(x0 + 14, yLow - 2, z0 + 6, x0 + 17, yHigh + 2, z0 + 8);
        List<BoundingBox> boxes = List.of(mineshaft);

        for (int c : new int[]{cx, cx + 1}) {
            CaveDecor.rivers(w.level(), FIELD, null, layers, c << 4, z0, MIN_Y, SEED, boxes, List.of(), w::voids,
                    new BlockPos.MutableBlockPos(), new BlockPos.MutableBlockPos());
        }

        assertWatertightAndSupported(w, x0, x0 + 31, z0, z0 + 15, yLow - 3, yHigh + 2);
        // No water inside the mineshaft bounding box.
        for (int z = mineshaft.minZ(); z <= mineshaft.maxZ(); z++)
            for (int x = mineshaft.minX(); x <= mineshaft.maxX(); x++)
                for (int y = mineshaft.minY(); y <= mineshaft.maxY(); y++)
                    assertFalse(isWater(w.get(new BlockPos(x, y, z))), "Water inside mineshaft at " + x + "," + y + "," + z);
    }

    @Test void overhangingRockShelfAndNarrowStripNeverLeakOrPlaceOrphanRims() {
        UnderLayers layers = UnderLayers.of(SEED, null);
        int[] spot = findKarstStepChunk(layers);
        int cx = spot[0], cz = spot[1], yLow = spot[2], yHigh = spot[3];
        int x0 = cx << 4, z0 = cz << 4;
        // A 1-block-wide exposed strip next to a deep drop: zero interior water -> zero orphan rim blocks!
        CaveShape strip = (x, y, z) -> {
            if (y > 140) return true;
            if (x == x0 + 8 && z >= z0 + 4 && z <= z0 + 11) return y > yLow - 2 && y <= yHigh + 3;
            if (x == x0 + 9 && z >= z0 + 4 && z <= z0 + 11) return y > yLow - 20 && y <= yHigh + 3;
            return false;
        };
        World wStrip = new World(strip);
        CaveDecor.rivers(wStrip.level(), FIELD, null, layers, x0, z0, MIN_Y, SEED, List.of(), List.of(), wStrip::voids,
                new BlockPos.MutableBlockPos(), new BlockPos.MutableBlockPos());
        assertTrue(wStrip.changed.isEmpty(), "Exposed 1-block strip with no interior water must not place orphan rims: " + wStrip.changed);

        // Overhanging 1-block rock shelf at y = yLow - 1 with air below it at y = yLow - 2.
        CaveShape shelf = (x, y, z) -> {
            if (y > 140) return true;
            if (x < x0 + 2 || x > x0 + 13 || z < z0 + 2 || z > z0 + 13) return false;
            if (x == x0 + 10 && z == z0 + 8) {
                if (y == yLow - 1) return false; // 1-block rock shelf
                return y >= yLow - 3 && y <= yHigh + 3; // air both above and under the shelf!
            }
            return y >= yLow - 3 && y <= yHigh + 3;
        };
        World wShelf = new World(shelf);
        CaveDecor.rivers(wShelf.level(), FIELD, null, layers, x0, z0, MIN_Y, SEED, List.of(), List.of(), wShelf::voids,
                new BlockPos.MutableBlockPos(), new BlockPos.MutableBlockPos());
        assertWatertightAndSupported(wShelf, x0 + 1, x0 + 14, z0 + 1, z0 + 14, yLow - 4, yHigh + 2);
    }

    @Test void vanillaDripstonePoolInNoiseRockAtChunkBorderStaysWatertight() {
        UnderLayers layers = UnderLayers.of(SEED, null);
        int[] spot = findKarstStepChunk(layers);
        int cx = spot[0], cz = spot[1], yLow = spot[2], yHigh = spot[3];
        int x0 = cx << 4, z0 = cz << 4;
        // Flat cave gallery crossing chunk border x = x0 + 15 | x0 + 16 with noise-rock floor at yLow - 1.
        CaveShape shape = (x, y, z) -> {
            if (y > 140) return true;
            if (x < x0 + 2 || x > x0 + 29 || z < z0 + 2 || z > z0 + 13) return false;
            return y > yLow - 1 && y <= yHigh + 4;
        };
        World w = new World(shape);
        // Simulate chunk cx running CaveDecor.rivers BEFORE chunk cx+1 ran vanilla dripstone_cluster,
        // then vanilla dripstone_cluster digging a 1-block water pool into the noise-rock floor at (x0+16, yLow-1, z0+7)
        // right before chunk cx+1 runs CaveDecor.rivers (exact failure mode caught on seed 2718281828 at 413,-29,416).
        CaveDecor.rivers(w.level(), FIELD, null, layers, x0, z0, MIN_Y, SEED, List.of(), List.of(), w::voids,
                new BlockPos.MutableBlockPos(), new BlockPos.MutableBlockPos());
        w.extra.put(new BlockPos(x0 + 16, yLow - 1, z0 + 7), Blocks.WATER.defaultBlockState());
        CaveDecor.rivers(w.level(), FIELD, null, layers, x0 + 16, z0, MIN_Y, SEED, List.of(), List.of(), w::voids,
                new BlockPos.MutableBlockPos(), new BlockPos.MutableBlockPos());

        assertWatertightAndSupported(w, x0 + 1, x0 + 30, z0 + 1, z0 + 14, yLow - 3, yHigh + 2);
        assertTrue(isWater(w.get(new BlockPos(x0 + 16, yLow, z0 + 7))),
                "Column over vanilla dripstone floor pool must fill cleanly instead of leaving a border air gap");
    }
}
