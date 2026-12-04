package dev.freshgenerator.underground;

import com.mojang.serialization.JsonOps;
import net.minecraft.nbt.NbtOps;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The voids of a chunk as its noise left them (CaveVoids): the bit of every block, below and above the chunk, and the
 * form they are saved in with the chunk (a persistent attachment: the voids of a chunk waiting for its neighbours survive
 * its unloading and a restart). */
class CaveVoidsTest {
    private static final int MIN_Y = -112, SECTIONS = 27;

    /** Voids of a chunk at (cx, cz): a cave of a few blocks round section borders and a section of air at the top. */
    private static CaveVoids.Snap snap() {
        long[][] open = new long[SECTIONS][];
        open[SECTIONS - 1] = CaveVoids.ALL;
        for (int[] b : BLOCKS) {
            int s = (b[1] - MIN_Y) >> 4;
            if (open[s] == null) open[s] = new long[64];
            int i = (b[1] & 15) << 8 | (b[2] & 15) << 4 | (b[0] & 15);
            open[s][i >> 6] |= 1L << (i & 63);
        }
        return new CaveVoids.Snap(MIN_Y, open);
    }
    /** Air blocks (world x, y, z of the chunk at -16, -16: negative coordinates), on both sides of section borders. */
    private static final int[][] BLOCKS = {{-16, -112, -16}, {-1, -97, -1}, {-1, -96, -1}, {-9, -1, -5}, {-9, 0, -5}, {-3, 15, -14}, {-3, 16, -14},
            {-16, 63, -1}, {-1, 191, -16}};

    @Test void everyBlockReadsItsOwnBit() {
        CaveVoids.Snap s = snap();
        java.util.Set<Long> air = new java.util.HashSet<>();
        for (int[] b : BLOCKS) air.add(((long) b[0] & 0xFFFFF) << 40 | ((long) b[1] & 0xFFFFF) << 20 | (b[2] & 0xFFFFF));
        int top = MIN_Y + 16 * (SECTIONS - 1);
        for (int y = MIN_Y; y < top; y++) for (int z = -16; z < 0; z++) for (int x = -16; x < 0; x++)
            assertEquals(air.contains(((long) x & 0xFFFFF) << 40 | ((long) y & 0xFFFFF) << 20 | (z & 0xFFFFF)), s.open(x, y, z), x + " " + y + " " + z);
        // The section of air alone, above the chunk (air) and below it (rock).
        assertTrue(s.open(-5, top, -5));
        assertTrue(s.open(-5, top + 15, -5));
        assertTrue(s.open(-5, MIN_Y + 16 * SECTIONS + 40, -5));
        assertFalse(s.open(-5, MIN_Y - 1, -5));
        assertFalse(s.open(-5, MIN_Y - 300, -5));
    }

    @Test void theVoidsSurviveTheirSavedForm() {
        CaveVoids.Snap s = snap();
        for (var ops : java.util.List.of(NbtOps.INSTANCE, JsonOps.INSTANCE)) {
            @SuppressWarnings({"unchecked", "rawtypes"}) var encoded = CaveVoids.CODEC.encodeStart((com.mojang.serialization.DynamicOps) ops, s).getOrThrow();
            @SuppressWarnings({"unchecked", "rawtypes"}) CaveVoids.Snap back = (CaveVoids.Snap) CaveVoids.CODEC.parse((com.mojang.serialization.DynamicOps) ops, encoded).getOrThrow();
            assertEquals(s.minY, back.minY);
            assertEquals(s.open.length, back.open.length);
            for (int i = 0; i < s.open.length; i++) {
                if (s.open[i] == null || s.open[i] == CaveVoids.ALL) assertSame(s.open[i], back.open[i], "section " + i);
                else assertArrayEquals(s.open[i], back.open[i], "section " + i);
            }
        }
    }

    @Test void aDamagedSaveIsNoVoids() {
        // A section of the wrong size is no voids (the lake that reaches the chunk is not made), never a wrong bit.
        var bad = com.google.gson.JsonParser.parseString("{\"min_y\":-112,\"sections\":27,\"open\":[{\"i\":3,\"bits\":[1,2,3]}]}");
        assertTrue(CaveVoids.CODEC.parse(JsonOps.INSTANCE, bad).isError());
        var outside = com.google.gson.JsonParser.parseString("{\"min_y\":-112,\"sections\":27,\"open\":[{\"i\":27}]}");
        assertTrue(CaveVoids.CODEC.parse(JsonOps.INSTANCE, outside).isError());
    }
}
