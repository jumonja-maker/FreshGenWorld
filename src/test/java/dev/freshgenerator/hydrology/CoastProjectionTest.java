package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.hydro.BaseTerrain;
import dev.freshgenerator.core.hydro.HydroInputs;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.biome.BiomeManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CoastProjectionTest {
    private static final long SEED = 3898172155166444119L;

    @BeforeAll static void boot() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private BaseTerrain bank(double wet, double dry) {
        return new BaseTerrain(new HydroInputs() {
            public double height(int x, int z) { return x < -1124 ? wet : dry; }
            public double continents(int x, int z) { return 0; }
            public double temperature(int x, int z) { return 0; }
            public double moisture(int x, int z) { return 0; }
            public double erosion(int x, int z) { return 0; }
        });
    }

    @Test void cliffIncludesTheActualQuartSelectedAtPlayerFeetWithoutMovingDeepWater() {
        var cliff = bank(41, 75);
        var projection = new CoastBiomes.ShoreProjection(SEED, cliff::at);
        int[] picked = new int[3];
        var vanilla = new BiomeManager((x, y, z) -> {
            picked[0] = x; picked[1] = y; picked[2] = z;
            return Holder.direct(null);
        }, BiomeManager.obfuscateSeed(SEED));
        vanilla.getBiome(-1124, 75, -2944);
        var edge = projection.edge(cliff, picked[0], picked[2]);
        assertTrue(edge.layers.get(picked[1]));
        assertFalse(edge.layers.get(13));
        assertSame(edge, projection.edge(cliff, picked[0], picked[2]));
        assertTrue(projection.edge(cliff, picked[0] - 4, picked[2]).layers.isEmpty());
        assertTrue(projection.edge(cliff, picked[0], picked[2]).layers.get(picked[1]));
    }

    @Test void beachAtSeaLevelIsDryButOneBlockOfWaterIsNot() {
        var beach = bank(62, 62.25);
        var projection = new CoastBiomes.ShoreProjection(SEED, beach::at);
        assertTrue(projection.edge(beach, -285, 0).layers.isEmpty());
        var edge = projection.edge(beach, -281, 0);
        assertTrue(edge.layers.get(15) && edge.layers.get(16));
        assertTrue(edge.layers.stream().allMatch(y -> y == 15 || y == 16));
    }

    @Test void gradedBankUsesFinalSurfaceEvenIfItsQuartWasDryBeforeGrading() {
        var base = bank(48, 73);
        var graded = bank(48, 63.5);
        var before = new CoastBiomes.ShoreProjection(SEED, base::at);
        var after = new CoastBiomes.ShoreProjection(SEED, graded::at);
        assertFalse(before.edge(base, -280, 0).layers.get(15));
        assertTrue(after.edge(base, -280, 0).layers.get(15));
        assertFalse(after.edge(base, -280, 0).layers.get(18));
    }
}
