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
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** The lakes in the basins of the cave floors (CaveWater.lakes) across the borders of chunks: decided from the voids the
 * noise left (CaveVoids), so every chunk of a basin finds the same lake and the water is the same whichever chunk is
 * decorated first; no water faces air beside or under it; lava and air cut after the noise stop a lake (code review 01.12). */
class CaveWaterLakesTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    static final int MIN_Y = -112, HEIGHT = 432, CELLS = HEIGHT >> 2, SEED = 42;

    /** An arctic strip of land about Y100 between two seas (x < -600, x > 1400), its ridge at x = 400: the rivers of the
     * drainage model run down to a sea. */
    record Arctic() implements HydroInputs {
        public double height(int x, int z) { return x < -600 || x > 1400 ? 40 : 94 + 0.01 * (1000 - Math.abs(x - 400)); }
        public double continents(int x, int z) { return x < -600 || x > 1400 ? -0.6 : 0.3; }
        public double temperature(int x, int z) { return -0.9; }
        public double moisture(int x, int z) { return 0; }
        public double erosion(int x, int z) { return 0; }
    }
    private static final HydroField FIELD = new HydroField(new HydroModel(new Arctic(), SEED));

    /** The cave the noise left: a pit (Y7) in the middle of a room (Y8) under a wider level (Y9) and a great hall over it
     * (Y10-12). The window of the chunk at x 0 (x -15..30) holds the room but not the level Y9 (x 5..40); the window of the
     * chunk at x 16 (x 1..46) holds that level too: the first fills the basin to Y8, the second to Y9. */
    /** 0: the cave above; 1: a shaft with sheer walls, 25 x 25 blocks, from Y7 up to Y20;
     * 2: an isolated 1-block rock bubble at (8, 12, 8) with no open cave headroom. */
    static int shape = 0;
    static boolean cave(int x, int y, int z) {
        if (shape == 2) return (x == 8 && y == 12 && z == 8) || y > 100;
        if (shape == 1) return x >= 0 && x <= 24 && z >= 0 && z <= 24 && y >= 7 && y <= 20 || y > 100;
        if (y == 7) return x >= 14 && x <= 17 && z >= 6 && z <= 9;
        if (y == 8) return x >= 10 && x <= 21 && z >= 5 && z <= 10;
        if (y == 9) return x >= 5 && x <= 40 && z >= 4 && z <= 11;
        if (y >= 10 && y <= 12) return x >= -50 && x <= 80 && z >= 2 && z <= 13;
        return y > 100;
    }

    /** A world of stone with the cave, its changes kept apart. */
    static final class World {
        final Map<BlockPos, BlockState> changed = new HashMap<>();
        final Map<BlockPos, BlockState> extra = new HashMap<>();
        BlockState get(BlockPos p) {
            BlockState s = changed.get(p);
            if (s != null) return s;
            s = extra.get(p);
            if (s != null) return s;
            if (p.getY() < MIN_Y) return Blocks.BEDROCK.defaultBlockState();
            return cave(p.getX(), p.getY(), p.getZ()) ? Blocks.AIR.defaultBlockState() : Blocks.STONE.defaultBlockState();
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
    }

    /** The voids of a chunk of the cave, as the noise left them (the extra blocks are features: not voids). */
    static CaveVoids.Snap voids(int cx, int cz) {
        long[][] open = new long[HEIGHT >> 4][];
        for (int s = 0; s < open.length; s++) {
            long[] bits = new long[64];
            boolean any = false;
            for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++)
                if (cave(cx * 16 + x, MIN_Y + s * 16 + y, cz * 16 + z)) { int i = y << 8 | z << 4 | x; bits[i >> 6] |= 1L << (i & 63); any = true; }
            open[s] = any ? bits : null;
        }
        return new CaveVoids.Snap(MIN_Y, open);
    }

    /** The lakes of chunk (cx, 0) of the world. */
    static void decorate(World w, int cx) {
        int x0 = cx * 16, z0 = 0;
        WorldGenLevel level = w.level();
        UnderLayers layers = UnderLayers.of(SEED, null);
        CaveDecor.Cols cols = new CaveDecor.Cols(FIELD, layers, null, x0, z0, SEED);
        java.util.Arrays.fill(cols.wet, 0);
        int[] surface = new int[256];
        java.util.Arrays.fill(surface, 100);
        CaveWater.lakes(level, x0, z0, MIN_Y + CaveDecor.DEEP_LAVA + 2, surface, cols, SEED, new int[16 * CELLS], CELLS, MIN_Y,
                FIELD, layers, null, null, List.of(), CaveWaterLakesTest::voids, new BlockPos.MutableBlockPos());
    }

    /** Water (the tags are not bound in a unit test: by the fluid itself). */
    private static boolean water(BlockState s) { return s.getFluidState().is(net.minecraft.world.level.material.Fluids.WATER); }

    @Test void theSameLakeWhicheverChunkComesFirst() {
        World a = new World(), b = new World();
        decorate(a, 0); decorate(a, 1);
        decorate(b, 1); decorate(b, 0);
        assertFalse(a.changed.isEmpty(), "no lake");
        assertEquals(a.changed, b.changed, "the lake depends on the order of the chunks");
        // The wider window raised the lake to Y9: its top freezes in the arctic, nothing under it is ice.
        for (var e : a.changed.entrySet()) {
            BlockPos p = e.getKey();
            if (p.getY() == 9) assertTrue(e.getValue().is(Blocks.ICE), "open top at " + p);
            else assertTrue(e.getValue().is(Blocks.WATER), "a sheet of ice inside the lake at " + p + ": " + e.getValue());
        }
        assertTrue(a.changed.keySet().stream().anyMatch(p -> p.getY() == 7) && a.changed.keySet().stream().anyMatch(p -> p.getY() == 9));
    }

    /** Every level of a lake is checked against the limits, also the one the water rose into: in a shaft with sheer walls
     * the rise took a whole layer of 625 blocks unchecked (audit 03.12: more than LAKE_VOLUME, deeper than LAKE_DEPTH). */
    @Test void aLakeInAShaftKeepsItsLimits() {
        shape = 1;
        try {
            World w = new World();
            decorate(w, 0); decorate(w, 1);
            int count = 0, lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
            for (var e : w.changed.entrySet()) {
                if (!water(e.getValue()) && !e.getValue().is(Blocks.ICE)) continue;
                count++; lo = Math.min(lo, e.getKey().getY()); hi = Math.max(hi, e.getKey().getY());
            }
            assertTrue(count > 0, "no lake in the shaft");
            assertTrue(count <= CaveWater.LAKE_VOLUME, "lake of " + count + " blocks");
            assertTrue(hi - lo + 1 <= CaveWater.LAKE_DEPTH, "lake " + (hi - lo + 1) + " deep");
        } finally { shape = 0; }
    }

    @Test void noWaterFacesAirBesideOrUnderIt() {
        World w = new World();
        decorate(w, 1); decorate(w, 0);
        assertTrue(w.changed.values().stream().anyMatch(CaveWaterLakesTest::water), "no water");
        for (var e : w.changed.entrySet()) {
            if (!water(e.getValue())) continue;
            BlockPos p = e.getKey();
            for (BlockPos n : List.of(p.east(), p.west(), p.north(), p.south(), p.below()))
                assertFalse(w.get(n).isAir(), "water at " + p + " beside air at " + n);
        }
    }

    @Test void lavaStopsALake() {
        World w = new World();
        // A lava source in the wall of the room (a lava spring of the game placed before).
        BlockPos lava = new BlockPos(9, 8, 7);
        w.extra.put(lava, Blocks.LAVA.defaultBlockState());
        decorate(w, 0);
        assertFalse(w.changed.isEmpty(), "the pit under the lava holds no lake");
        for (BlockPos p : w.changed.keySet()) {
            assertTrue(p.getY() <= 7, "the lake rose to the lava at " + p);
            assertTrue(p.distManhattan(lava) > 1, "water beside the lava at " + p);
        }
    }

    @Test void airCutAfterTheNoiseStopsALake() {
        World w = new World();
        // A dungeon of a neighbour cut into the wall of the room after the noise: not flooded, the lake keeps below it.
        BlockPos room = new BlockPos(9, 8, 6);
        w.extra.put(room, Blocks.CAVE_AIR.defaultBlockState());
        decorate(w, 0);
        assertFalse(w.changed.isEmpty());
        assertNull(w.changed.get(room), "the cut air was flooded");
        for (BlockPos p : w.changed.keySet()) assertTrue(p.getY() <= 7, "the lake rose beside the cut air at " + p);
    }

    @Test void aChunkWithoutItsVoidsMakesNoLake() {
        World w = new World();
        WorldGenLevel level = w.level();
        UnderLayers layers = UnderLayers.of(SEED, null);
        CaveDecor.Cols cols = new CaveDecor.Cols(FIELD, layers, null, 0, 0, SEED);
        java.util.Arrays.fill(cols.wet, 0);
        int[] surface = new int[256];
        java.util.Arrays.fill(surface, 100);
        // The chunk itself has no voids (an earlier build): no lake from it.
        CaveWater.lakes(level, 0, 0, MIN_Y + CaveDecor.DEEP_LAVA + 2, surface, cols, SEED, new int[16 * CELLS], CELLS, MIN_Y,
                FIELD, layers, null, null, List.of(), (cx, cz) -> cx == 0 && cz == 0 ? null : voids(cx, cz), new BlockPos.MutableBlockPos());
        assertTrue(w.changed.isEmpty());
        // A neighbour without voids stops a lake that reaches it: the pit of chunk 0 reaches chunk 1 (x 16, 17).
        CaveWater.lakes(level, 0, 0, MIN_Y + CaveDecor.DEEP_LAVA + 2, surface, cols, SEED, new int[16 * CELLS], CELLS, MIN_Y,
                FIELD, layers, null, null, List.of(), (cx, cz) -> cx == 1 ? null : voids(cx, cz), new BlockPos.MutableBlockPos());
        assertTrue(w.changed.isEmpty(), "a lake into a chunk whose voids are not known");
    }

    @Test void isolatedRockBubbleIsNeverFilledWithWater() {
        shape = 2;
        try {
            World w = new World();
            decorate(w, 0);
            assertTrue(w.changed.isEmpty(), "sealed 1-block rock cavity must never receive trapped water");
        } finally { shape = 0; }
    }
}
