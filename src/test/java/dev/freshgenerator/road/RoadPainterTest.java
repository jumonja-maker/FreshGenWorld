package dev.freshgenerator.road;

import dev.freshgenerator.core.road.RoadLine;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** The blocks of a worn path (code audit 01.12: dirt_path alone, holes on the axis where trees grew). */
class RoadPainterTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @Test void nativeBlocksAndNothingTakesRootOnTheAxis() {
        Set<Block> path = Set.of(Blocks.DIRT_PATH, Blocks.GRAVEL, Blocks.COARSE_DIRT, Blocks.PODZOL, Blocks.ROOTED_DIRT, Blocks.MUD);
        Map<String, Map<Block, Integer>> edges = new HashMap<>();
        int axisPath = 0, axisAll = 0;
        for (String climate : List.of("open", "conifer", "forest", "dry", "arid", "cold"))
            for (int surface = 0; surface < 4; surface++)
                for (int x = -150; x < 150; x++) for (int z = -40; z < 40; z++) {
                    Block a = RoadPainter.material(RoadPainter.AXIS, surface, climate, 42, x, z).getBlock();
                    Block e = RoadPainter.material(RoadPainter.EDGE, surface, climate, 42, x, z).getBlock();
                    assertTrue(a == Blocks.DIRT_PATH || a == Blocks.GRAVEL, "no soil a tree or plant takes root in on the axis: " + a);
                    assertTrue(path.contains(e), "a native path block: " + e);
                    if (surface == 0) { axisAll++; if (a == Blocks.DIRT_PATH) axisPath++; }
                    edges.computeIfAbsent(climate + "/" + surface, k -> new HashMap<>()).merge(e, 1, Integer::sum);
                }
        assertTrue(axisPath > 0.85 * axisAll, "mostly a dirt path on level dry ground: " + axisPath + " of " + axisAll);
        assertTrue(edges.get("conifer/0").containsKey(Blocks.PODZOL), "podzol at the edges in the taiga");
        assertTrue(edges.get("forest/0").containsKey(Blocks.ROOTED_DIRT), "rooted dirt in forests");
        assertTrue(edges.get("open/1").containsKey(Blocks.MUD) && !edges.get("open/0").containsKey(Blocks.MUD), "mud only by the water");
        assertTrue(edges.get("dry/0").getOrDefault(Blocks.COARSE_DIRT, 0) > edges.get("cold/0").getOrDefault(Blocks.COARSE_DIRT, 0), "coarse dirt on dry land");
        assertTrue(edges.get("open/2").getOrDefault(Blocks.GRAVEL, 0) > 2 * edges.get("open/0").getOrDefault(Blocks.GRAVEL, 0), "gravel on slopes");
    }

    @Test void theAxisOfAPaintedStretchHasNoHoles() {
        for (float density : new float[]{0.75f, 0.8f, 1f}) {
            assertEquals(1, RoadLine.chance(0.3, 1.0, density), 1e-9);
            assertEquals(1, RoadLine.chance(RoadLine.AXIS, 0.55, density), 1e-9);
        }
        assertTrue(RoadLine.chance(0.3, 1.0, 0.25f) < 0.5, "fading into a gap");
        assertEquals(0.9 * 0.8, RoadLine.chance(0.9, 1.0, 0.8f), 1e-6);
        assertEquals(0.45 * 0.8, RoadLine.chance(1.3, 1.0, 0.8f), 1e-6);
        assertEquals(0, RoadLine.chance(1.6, 1.0, 0.8f), 1e-9);
    }

    @Test void thresholdsFollowTheShares() {
        double last = -1;
        for (double share = 0; share <= 1; share += 0.01) {
            double t = RoadPainter.threshold(share);
            assertTrue(t >= last, "monotonic at " + share);
            last = t;
        }
        assertEquals(0.501, RoadPainter.threshold(0.5), 1e-9);
    }
}
