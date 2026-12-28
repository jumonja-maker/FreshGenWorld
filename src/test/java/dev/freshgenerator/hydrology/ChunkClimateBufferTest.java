package dev.freshgenerator.hydrology;

import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class ChunkClimateBufferTest {
    private static final Climate.TargetPoint POINT = new Climate.TargetPoint(Long.MIN_VALUE, -2, 3, 4, -5, Long.MAX_VALUE);

    @Test void everyLookupUsesNativeCoordinatesAndReusesOnlyScratch() throws Exception {
        var nativeArray = Climate.TargetPoint.class.getDeclaredMethod("toParameterArray");
        nativeArray.setAccessible(true);
        AtomicReference<long[]> seen = new AtomicReference<>();
        NoiseBiomeResolver query = ChunkClimateBuffer.wrap((x, y, z) -> {
            seen.set(ChunkClimateBuffer.borrow(new Climate.TargetPoint(x, -2, 3, 4, y, z)));
            assertNull(ChunkClimateBuffer.borrow(POINT));
            return null;
        });
        long[] first = null;
        for (int y = -28; y < 80; y++) {
            query.getNoiseBiome(-5000, y, -75000);
            if (first == null) first = seen.get();
            assertSame(first, seen.get());
            assertArrayEquals((long[]) nativeArray.invoke(new Climate.TargetPoint(-5000, -2, 3, 4, y, -75000)), first);
            Arrays.fill(first, 123);
            assertNull(ChunkClimateBuffer.borrow(POINT));
        }
    }

    @Test void nestedAndFailedLookupsRestoreScope() {
        var nested = ChunkClimateBuffer.wrap((x, y, z) -> {
            assertNull(ChunkClimateBuffer.borrow(POINT));
            return null;
        });
        var outer = ChunkClimateBuffer.wrap((x, y, z) -> {
            nested.getNoiseBiome(x, y, z);
            long[] data = ChunkClimateBuffer.borrow(POINT);
            nested.getNoiseBiome(x, y, z);
            assertArrayEquals(new long[]{Long.MIN_VALUE, -2, 3, 4, -5, Long.MAX_VALUE, 0}, data);
            throw new IllegalStateException("synthetic failure");
        });
        assertThrows(IllegalStateException.class, () -> outer.getNoiseBiome(1, 2, 3));
        assertNull(ChunkClimateBuffer.borrow(POINT));
    }

    @Test void sameResolverNeverSharesArraysAcrossWorkers() throws Exception {
        AtomicReference<long[]> seen = new AtomicReference<>();
        var resolver = ChunkClimateBuffer.wrap((x, y, z) -> {
            seen.set(ChunkClimateBuffer.borrow(POINT));
            return null;
        });
        resolver.getNoiseBiome(0, 0, 0);
        long[] first = seen.get();
        FutureTask<long[]> other = new FutureTask<>(() -> {
            resolver.getNoiseBiome(0, 0, 0);
            return seen.get();
        });
        Thread.ofPlatform().start(other);
        assertNotNull(first);
        assertNotNull(other.get());
        assertNotSame(first, other.get());
    }
}
