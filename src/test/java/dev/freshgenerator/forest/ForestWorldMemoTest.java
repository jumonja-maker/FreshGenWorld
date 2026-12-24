package dev.freshgenerator.forest;

import java.util.HashSet;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ForestWorldMemoTest {
    @Test void liveAndGeneratingKeysAreDisjointAcrossNegativeAndPositiveWorldEdges() {
        var keys = new HashSet<Long>();
        int[] points = {-937505, -937500, -5, -1, 0, 1, 5, 937500, 937505};
        for (int x : points) for (int z : points) for (boolean complete : new boolean[]{true, false})
            assertTrue(keys.add(ForestWorldMemo.vertexKey(x, z, complete)));
    }

    @Test void completedStandIgnoresLivePreviewAndReusesComputedRings() throws Exception {
        var vertex = ForestWorldMemo.class.getDeclaredMethod("interiorityAtVertex", int.class, int.class,
                NoiseBiomeResolver.class, boolean.class);
        vertex.setAccessible(true);
        var memo = new ForestWorldMemo();
        var calls = new AtomicInteger();
        var sampled = new HashSet<Long>();
        Holder<Biome> stub = Holder.direct(null);
        NoiseBiomeResolver source = (qx, qy, qz) -> {
            calls.incrementAndGet();
            sampled.add(((long) qx << 32) ^ (qz & 0xFFFFFFFFL));
            return stub;
        };
        for (boolean complete : new boolean[]{false, true}) {
            memo.biomeIds.put(stub, complete ? "minecraft:birch_forest" : "minecraft:ocean");
            calls.set(0);
            sampled.clear();
            for (int x = -1; x <= 0; x++) for (int z = -1; z <= 0; z++) {
                float value = (float) vertex.invoke(memo, x, z, source, complete);
                if (complete) assertTrue(value > 0.6f);
                else assertEquals(0f, value, 0.0001f);
            }
            assertEquals(56, calls.get());
            assertEquals(56, sampled.size());
        }
        calls.set(0);
        for (boolean complete : new boolean[]{true, false}) {
            float value = (float) vertex.invoke(memo, 0, 0, source, complete);
            if (complete) assertTrue(value > 0.6f);
            else assertEquals(0f, value, 0.0001f);
        }
        assertEquals(0, calls.get());
    }
}

