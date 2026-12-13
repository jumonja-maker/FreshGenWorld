package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeGrowthSolver;
import dev.freshgenerator.core.tree.TreeSiteForces;
import dev.freshgenerator.core.tree.TreeSpecies;
import dev.freshgenerator.core.tree.TreeVoxelGraph;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Regression lock for BUG-H01: MC 26.4 WorldGenRegion.hasChunk returns true out to radius 8 (STRUCTURE_STARTS),
 * while TERRAIN/blocks are only safe inside writeRadius = 1. DynamicTreeWorldgen.canReadTerrain enforces
 * isWithinWriteZone so LocalTreeBuffer, DynamicDeadwood, UndergroundRootSolver, and IceSprings never read outside
 * writeRadius even at the extreme outer corner of the 3x3 write zone. */
class WorldGenRegionWriteZoneGuardTest {
    @BeforeAll
    static void init() {
        TreeTestFixture.initBlocks();
    }

    /** Subclass of real MC 26.4 WorldGenRegion with writeRadius=1, hasChunk==true out to radius 8,
     * and hard assertions if any code reads blocks/chunks/height outside writeRadius=1. */
    private static final class GuardedRegion extends WorldGenRegion {
        Map<BlockPos, BlockState> blocks;
        AtomicInteger outOfZoneReads;

        private GuardedRegion() {
            super(null, null, null, null);
            throw new AssertionError("Allocate via allocateGuarded()");
        }

        static GuardedRegion allocate(int centerX, int centerZ, int writeRadius) throws Exception {
            Field uf = Unsafe.class.getDeclaredField("theUnsafe");
            uf.setAccessible(true);
            Unsafe unsafe = (Unsafe) uf.get(null);
            GuardedRegion r = (GuardedRegion) unsafe.allocateInstance(GuardedRegion.class);
            setField(WorldGenRegion.class, r, "centerChunkX", centerX);
            setField(WorldGenRegion.class, r, "centerChunkZ", centerZ);
            setField(WorldGenRegion.class, r, "writeRadius", writeRadius);
            r.blocks = new HashMap<>();
            r.outOfZoneReads = new AtomicInteger();
            return r;
        }

        private static void setField(Class<?> cls, Object target, String name, int val) throws Exception {
            Field f = cls.getDeclaredField(name);
            f.setAccessible(true);
            f.setInt(target, val);
        }

        private void assertInWriteZone(int cx, int cz, String op) {
            if (!isWithinWriteZone(new BlockPos(cx << 4, 64, cz << 4))) {
                outOfZoneReads.incrementAndGet();
                throw new AssertionError("Illegal " + op + " outside writeRadius=1 at chunk (" + cx + "," + cz + ")");
            }
        }

        @Override public ChunkPos getCenter() { return new ChunkPos(0, 0); }
        @Override public int getMinY() { return -64; }
        @Override public int getHeight() { return 384; }
        @Override public boolean isInsideBuildHeight(int y) { return y >= -64 && y <= 319; }
        @Override public boolean hasChunk(int cx, int cz) { return Math.abs(cx) <= 8 && Math.abs(cz) <= 8; }
        @Override public boolean ensureCanWrite(BlockPos pos) { return isWithinWriteZone(pos); }

        @Override public BlockState getBlockState(BlockPos pos) {
            assertInWriteZone(pos.getX() >> 4, pos.getZ() >> 4, "getBlockState");
            BlockState explicit = blocks.get(pos);
            if (explicit != null) return explicit;
            if (pos.getY() == 64) return Blocks.GRASS_BLOCK.defaultBlockState();
            if (pos.getY() < 64) return Blocks.DIRT.defaultBlockState();
            return Blocks.AIR.defaultBlockState();
        }

        @Override public int getHeight(Heightmap.Types type, int x, int z) {
            assertInWriteZone(x >> 4, z >> 4, "getHeight");
            return 65;
        }

        @Override public boolean setBlock(BlockPos pos, BlockState state, int flags, int maxUpdateDepth) {
            assertInWriteZone(pos.getX() >> 4, pos.getZ() >> 4, "setBlock");
            if (state.isAir()) blocks.remove(pos.immutable());
            else blocks.put(pos.immutable(), state);
            return true;
        }

        @Override public ChunkAccess getChunk(int cx, int cz, ChunkStatus status, boolean load) {
            assertInWriteZone(cx, cz, "getChunk");
            return null;
        }

        @Override public int getBrightness(LightLayer layer, BlockPos pos) {
            assertInWriteZone(pos.getX() >> 4, pos.getZ() >> 4, "getBrightness");
            return layer == LightLayer.SKY ? 15 : 0;
        }
    }

    @Test
    void canReadTerrainStrictlyEnforcesWriteRadiusOneEvenWhenHasChunkIsTrueToRadiusEight() throws Exception {
        GuardedRegion region = GuardedRegion.allocate(0, 0, 1);

        // Verify raw WorldGenRegion.hasChunk is true out to radius 8, while canReadTerrain stops strictly at radius 1.
        for (int cz = -8; cz <= 8; cz++) {
            for (int cx = -8; cx <= 8; cx++) {
                assertTrue(region.hasChunk(cx, cz), "precondition: hasChunk must be true within radius 8");
                boolean expectedSafe = Math.abs(cx) <= 1 && Math.abs(cz) <= 1;
                assertEquals(expectedSafe, DynamicTreeWorldgen.canReadTerrain(region, cx, cz),
                        "canReadTerrain(cx,cz) mismatch at (" + cx + "," + cz + ")");
                assertEquals(expectedSafe, DynamicTreeWorldgen.canReadTerrain(region, new BlockPos((cx << 4) + 8, 65, (cz << 4) + 8)),
                        "canReadTerrain(BlockPos) mismatch at (" + cx + "," + cz + ")");
            }
        }

        // Also verify multi-chunk DH-style region (writeRadius = 3) is respected by isWithinWriteZone!
        GuardedRegion dhRegion = GuardedRegion.allocate(0, 0, 3);
        assertTrue(DynamicTreeWorldgen.canReadTerrain(dhRegion, 3, -3),
                "multi-chunk WorldGenRegion with writeRadius=3 must allow reads inside its write zone");
        assertFalse(DynamicTreeWorldgen.canReadTerrain(dhRegion, 4, 0),
                "multi-chunk WorldGenRegion with writeRadius=3 must reject reads outside its write zone");
    }

    @Test
    void localTreeBufferAtOuterWriteZoneCornerNeverReadsOutsideWriteRadius() throws Exception {
        GuardedRegion region = GuardedRegion.allocate(0, 0, 1);
        // Place tree at (30, 65, 30) — right inside the outer corner of chunk (1,1);
        // LocalTreeBuffer's ±14-block reach extends up to x=44 (chunk 2) and z=44 (chunk 2),
        // where hasChunk(2,2) == true, so without canReadTerrain it would crash on getBlockState/getHeight!
        BlockPos cornerOrigin = new BlockPos(30, 65, 30);
        TreeSiteForces site = TreeSiteForces.flat();
        LocalTreeBuffer buf = new LocalTreeBuffer(region, cornerOrigin, TreeSpecies.OAK, site,
                LocalTreeBuffer.Protection.ALLOW_ALL, false, Set.of(), Set.of());
        TreeVoxelGraph g = new TreeGrowthSolver(TreeSpecies.OAK, site, 777L, buf).growToStage(15);

        assertDoesNotThrow(() -> {
            buf.stage(g, 15, false);
            buf.flush();
        }, "LocalTreeBuffer must never read or write outside WorldGenRegion writeRadius=1");
        assertEquals(0, region.outOfZoneReads.get(), "zero out-of-write-zone reads permitted");
    }
}
