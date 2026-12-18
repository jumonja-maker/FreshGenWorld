package dev.freshgenerator.tree;

import com.sun.management.ThreadMXBean;
import dev.freshgenerator.core.CaveRooms;
import dev.freshgenerator.core.hydro.HydroClimate;
import dev.freshgenerator.core.hydro.HydroInputs;
import dev.freshgenerator.core.hydro.HydroModel;
import dev.freshgenerator.landform.CaveRoomDensity;
import dev.freshgenerator.underground.IceLavaCraters;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Targeted equivalence & allocation regression tests for the 4 Stage-1 worldgen optimizations:
 * HydroModel.setting, IceCraterDecor.thermal, CaveRoomDensity.Model, and TreeCorridor.ceiling.
 */
class WorldgenStage1OptimizationTest {
    @BeforeAll
    static void setup() {
        TreeTestFixture.initBlocks();
    }

    private static long threadAllocBytes() {
        return ((ThreadMXBean) ManagementFactory.getThreadMXBean()).getCurrentThreadAllocatedBytes();
    }

    @Test
    void hydroModelSettingPreservesAllOrdinalsHighBitAndDryOnlyWithZeroAllocations() {
        HydroInputs inputs = new HydroInputs() {
            @Override public double height(int x, int z) { return 64.0 + 35.0 * Math.sin(x * 0.004) * Math.cos(z * 0.004); }
            @Override public double continents(int x, int z) { return 0.35 + 0.5 * Math.sin(x * 0.002); }
            @Override public double temperature(int x, int z) { return 0.25 + 0.65 * Math.cos(z * 0.003); }
            @Override public double moisture(int x, int z) { return 0.20 + 0.55 * Math.sin(x * 0.0035); }
            @Override public double erosion(int x, int z) { return 0.40 + 0.35 * Math.cos((x - z) * 0.003); }
            @Override public boolean seaNear(int x, int z) { return ((x >> 6) & 1) == 0; }
        };
        HydroModel normal = new HydroModel(inputs, 42L, false);
        HydroModel dry = new HydroModel(inputs, 42L, true);
        long[] keys = new long[256];
        for (int i = 0; i < keys.length; i++) {
            keys[i] = HydroModel.nodeAt(((i & 15) - 8) * 32, ((i >> 4) - 8) * 32);
            assertSame(dry.setting(keys[i]), normal.setting(keys[i]), "normal vs dryOnly at i=" + i);
        }
        // Warm & measure zero allocations on tile-backed setting() lookups
        int sum = 0;
        for (int r = 0; r < 50; r++) for (long k : keys) sum += normal.setting(k).ordinal();
        long before = threadAllocBytes();
        for (int r = 0; r < 200; r++) for (long k : keys) sum += normal.setting(k).ordinal();
        long delta = threadAllocBytes() - before;
        assertTrue(sum >= 0);
        assertTrue(delta < 4096, "HydroModel.setting should not allocate Setting[] per call, got " + delta + " B");
    }

    @Test
    void iceCraterDecorThermalMatchesReferenceAcrossEmptySingleMultiAndExactBoundary() throws Exception {
        Class<?> dec = Class.forName("dev.freshgenerator.underground.IceCraterDecor");
        Method thermal = dec.getDeclaredMethod("thermal", List.class, int.class, int.class, int.class);
        thermal.setAccessible(true);

        List<IceLavaCraters.Crater> empty = List.of();
        IceLavaCraters.Crater c1 = new IceLavaCraters.Crater(100, -50, -200, 5.0);
        IceLavaCraters.Crater c2 = new IceLavaCraters.Crater(130, -52, -195, 4.5);
        List<IceLavaCraters.Crater> single = List.of(c1);
        List<IceLavaCraters.Crater> multi = new ArrayList<>(List.of(c1, c2));

        // Exact boundary checks (rPool=5.0, rThermal=18.5; y in [-55..-50])
        assertFalse((Boolean) thermal.invoke(null, empty, 100, -50, -200));
        assertTrue((Boolean) thermal.invoke(null, single, 118, -50, -200));  // dist = 13.0 <= 13.5
        assertFalse((Boolean) thermal.invoke(null, single, 119, -50, -200)); // dist = 14.0 > 13.5
        assertTrue((Boolean) thermal.invoke(null, single, 100, -37, -200));  // dy = 13 <= 13.5
        assertFalse((Boolean) thermal.invoke(null, single, 100, -36, -200)); // dy = 14 > 13.5
        assertTrue((Boolean) thermal.invoke(null, single, 100, -68, -200));  // below pool bottom -55 by 13 <= 13.5
        assertFalse((Boolean) thermal.invoke(null, single, 100, -69, -200)); // below pool bottom -55 by 14 > 13.5

        for (int dx = -25; dx <= 55; dx += 3) {
            for (int dy = -20; dy <= 20; dy += 4) {
                for (int dz = -25; dz <= 30; dz += 5) {
                    int x = 100 + dx, y = -50 + dy, z = -200 + dz;
                    boolean want = false;
                    for (var c : multi) if (c.containsThermal(x, y, z)) { want = true; break; }
                    assertEquals(want, thermal.invoke(null, multi, x, y, z), "mismatch at " + x + "," + y + "," + z);
                }
            }
        }
    }

    @Test
    void caveRoomDensityModelIsolatesPerWorldLookupAndMatchesReferenceBitForBit() throws Exception {
        Constructor<?> ctor = CaveRoomDensity.Model.class.getDeclaredConstructor(CaveRooms.class);
        ctor.setAccessible(true);
        Method val = CaveRoomDensity.Model.class.getDeclaredMethod("value", int.class, int.class, int.class, boolean.class);
        val.setAccessible(true);

        CaveRooms rA = new CaveRooms(42L);
        CaveRooms rB = new CaveRooms(99991L);
        CaveRoomDensity.Model mA = (CaveRoomDensity.Model) ctor.newInstance(rA);
        CaveRoomDensity.Model mB = (CaveRoomDensity.Model) ctor.newInstance(rB);

        // Locate a real room on seed A and verify bit-exact equality + isolation from seed B
        CaveRooms.Room roomA = null;
        for (int i = -6; i <= 6 && roomA == null; i++) {
            for (int j = -6; j <= 6 && roomA == null; j++) {
                roomA = rA.room(i, j);
            }
        }
        assertNotNull(roomA);
        int cx = (int) Math.round(roomA.x), cy = (int) Math.round(roomA.y), cz = (int) Math.round(roomA.z);
        int diffsBetweenWorlds = 0;
        for (int dx = -60; dx <= 60; dx += 6) {
            for (int dz = -60; dz <= 60; dz += 6) {
                int x = cx + dx, z = cz + dz;
                CaveRooms.Room refNear = rA.near(x, z, rA::room);
                CaveRooms.Room gotNear = mA.near(x, z);
                if (refNear == null) assertNull(gotNear);
                else {
                    assertNotNull(gotNear);
                    assertEquals(Double.doubleToRawLongBits(refNear.x), Double.doubleToRawLongBits(gotNear.x));
                    assertEquals(Double.doubleToRawLongBits(refNear.z), Double.doubleToRawLongBits(gotNear.z));
                }
                assertEquals(
                        rA.domesTouch(x - 4, cy - 8, z - 4, x + 4, cy + 8, z + 4, rA::room),
                        mA.domesTouch(x - 4, cy - 8, z - 4, x + 4, cy + 8, z + 4));
                for (int y = cy - 20; y <= cy + 20; y += 10) {
                    float expectedRoom = refNear == null ? 2f : (float) Math.min(2, rA.density(refNear, x, y, z));
                    float expectedShell = refNear == null ? 0f : (float) CaveRooms.shell(refNear, x, y, z);
                    float gotRoom = (Float) val.invoke(mA, x, y, z, false);
                    float gotShell = (Float) val.invoke(mA, x, y, z, true);
                    assertEquals(Float.floatToRawIntBits(expectedRoom), Float.floatToRawIntBits(gotRoom));
                    assertEquals(Float.floatToRawIntBits(expectedShell), Float.floatToRawIntBits(gotShell));
                    float gotB = (Float) val.invoke(mB, x, y, z, false);
                    if (Float.floatToRawIntBits(gotRoom) != Float.floatToRawIntBits(gotB)) diffsBetweenWorlds++;
                }
            }
        }
        assertTrue(diffsBetweenWorlds > 0, "Two separate Model instances must never share roomLookup or cells");
    }

    @Test
    void treeCorridorCeilingPreservesInclusive59BlockScanAndRoadClearance() throws Exception {
        var world = new TreeTestFixture.MiniWorld(64);
        BlockPos origin = new BlockPos(0, 64, 0);

        // Column (2, *, 0): dirt_path at Y=64 beneath water + oak leaves -> ceiling must be 64 + 4 = 68!
        world.blocks.put(new BlockPos(2, 64, 0), Blocks.DIRT_PATH.defaultBlockState());
        world.blocks.put(new BlockPos(2, 65, 0), Blocks.WATER.defaultBlockState());
        world.blocks.put(new BlockPos(2, 66, 0), Blocks.OAK_LEAVES.defaultBlockState());

        // Column (4, *, 0): natural grass/stone at Y=64 -> ceiling must be NONE (allows growth at Y=65)!
        world.blocks.put(new BlockPos(4, 64, 0), Blocks.GRASS_BLOCK.defaultBlockState());

        // Column (6, *, 0): cobblestone at exact origin.y - 16 = 48 (inclusive!) with open air 49..64 -> ceiling = 52!
        world.blocks.put(new BlockPos(6, 48, 0), Blocks.COBBLESTONE.defaultBlockState());
        for (int y = 49; y <= 64; y++) world.blocks.put(new BlockPos(6, y, 0), Blocks.AIR.defaultBlockState());

        // Column (8, *, 0): cobblestone at origin.y - 17 = 47 (1 block below limit) -> NONE!
        world.blocks.put(new BlockPos(8, 47, 0), Blocks.COBBLESTONE.defaultBlockState());
        for (int y = 48; y <= 64; y++) world.blocks.put(new BlockPos(8, y, 0), Blocks.AIR.defaultBlockState());

        // Column (10, *, 0): surface = 110 -> exact surface - 58 = 52 (59 inclusive reads!) hits cobblestone -> ceiling = 56!
        world.blocks.put(new BlockPos(10, 110, 0), Blocks.OAK_LEAVES.defaultBlockState());
        world.blocks.put(new BlockPos(10, 52, 0), Blocks.COBBLESTONE.defaultBlockState());
        for (int y = 53; y <= 64; y++) world.blocks.put(new BlockPos(10, y, 0), Blocks.AIR.defaultBlockState());

        // Column (12, *, 0): surface = 110 -> 1 block below surface - 58 at y = 51 -> NONE (exactly 59 reads stop at 52)!
        world.blocks.put(new BlockPos(12, 110, 0), Blocks.OAK_LEAVES.defaultBlockState());
        world.blocks.put(new BlockPos(12, 51, 0), Blocks.COBBLESTONE.defaultBlockState());
        for (int y = 52; y <= 64; y++) world.blocks.put(new BlockPos(12, y, 0), Blocks.AIR.defaultBlockState());

        // Wrap world.level so getLevel() returns null (gen == null -> NO_ROAD) and we can count distinct BlockPos instances
        java.util.IdentityHashMap<BlockPos, Boolean> seenPositions = new java.util.IdentityHashMap<>();
        int[] blockReads = {0};
        net.minecraft.world.level.WorldGenLevel proxyLevel = (net.minecraft.world.level.WorldGenLevel)
                java.lang.reflect.Proxy.newProxyInstance(
                        net.minecraft.world.level.WorldGenLevel.class.getClassLoader(),
                        new Class<?>[]{net.minecraft.world.level.WorldGenLevel.class},
                        (p, m, a) -> {
                            if ("getLevel".equals(m.getName())) return null;
                            if ("getBlockState".equals(m.getName()) && a != null && a.length == 1 && a[0] instanceof BlockPos bp) {
                                seenPositions.put(bp, Boolean.TRUE);
                                blockReads[0]++;
                            }
                            return m.invoke(world.level, a);
                        });

        Class<?> corridorCls = Class.forName("dev.freshgenerator.tree.DynamicTreeWorldgen$TreeCorridor");
        Constructor<?> ctor = corridorCls.getDeclaredConstructor(
                net.minecraft.world.level.WorldGenLevel.class,
                net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator.class,
                BlockPos.class);
        ctor.setAccessible(true);
        LocalTreeBuffer.Protection guard = (LocalTreeBuffer.Protection) ctor.newInstance(proxyLevel, null, origin);

        // Road column (2, *, 0): ceiling == 68 => y <= 68 blocked, y == 69 allowed
        BlockPos roadProbe = new BlockPos(2, 68, 0);
        assertFalse(guard.allows(roadProbe), "y == roadY + 4 must be blocked");
        assertEquals(new BlockPos(2, 68, 0), roadProbe, "caller BlockPos must never be mutated");
        assertTrue(guard.allows(new BlockPos(2, 69, 0)), "y == roadY + 5 must be allowed");

        // Natural grass column (4, *, 0): ceiling == NONE => y == 65 allowed
        assertTrue(guard.allows(new BlockPos(4, 65, 0)), "natural grass column must allow growth");

        // Exact inclusive lower bound (6, *, 0) at y=48: ceiling == 52 => y=52 blocked, y=53 allowed
        seenPositions.clear();
        blockReads[0] = 0;
        assertFalse(guard.allows(new BlockPos(6, 52, 0)), "inclusive limit y=origin.y-16 must detect cobblestone");
        assertTrue(blockReads[0] >= 16, "must scan down to inclusive limit y=48, reads=" + blockReads[0]);
        assertEquals(1, seenPositions.size(), "ceiling loop must reuse a single local MutableBlockPos");
        assertTrue(guard.allows(new BlockPos(6, 53, 0)), "above cobblestone ceiling y=53 must be allowed");

        // 1 block past inclusive lower bound (8, *, 0) at y=47: must NOT detect cobblestone -> y=52 allowed
        assertTrue(guard.allows(new BlockPos(8, 52, 0)), "below inclusive limit y=origin.y-17 must return NONE");

        // Exact 59-block inclusive scan (surface=110 down to limit=52): hits cobblestone at y=52 -> ceiling=56
        seenPositions.clear();
        blockReads[0] = 0;
        assertFalse(guard.allows(new BlockPos(10, 56, 0)), "59th inclusive read at surface-58 must detect cobblestone");
        assertEquals(59, blockReads[0], "surface=110 down to limit=52 must perform exactly 59 reads");
        assertEquals(1, seenPositions.size(), "all 59 reads must reuse the single local MutableBlockPos");
        assertTrue(guard.allows(new BlockPos(10, 57, 0)), "above y=52+4 ceiling must be allowed");

        // 1 block past surface-58 at y=51 -> stops at 52 after 59 reads and returns NONE
        seenPositions.clear();
        blockReads[0] = 0;
        assertTrue(guard.allows(new BlockPos(12, 55, 0)), "cobblestone at surface-59 must not block");
        assertEquals(59, blockReads[0], "must stop after exactly 59 reads at limit=surface-58");
        assertEquals(1, seenPositions.size(), "must reuse single local MutableBlockPos");
    }
}
