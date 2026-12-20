package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.GradientNoise;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.IdentityHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class BiomeSoilTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @FunctionalInterface interface Cover { Block pick(int x, int z); }
    private static final int N = 256 * 256;
    private static Map<Block, Integer> counts(Cover cover) {
        var result = new IdentityHashMap<Block, Integer>();
        for (int x = -128; x < 128; x++) for (int z = -128; z < 128; z++)
            result.merge(cover.pick(x, z), 1, Integer::sum);
        return result;
    }
    private static int total(Map<Block, Integer> result, Block... blocks) {
        int count = 0;
        for (var b : blocks) count += result.getOrDefault(b, 0);
        return count;
    }
    private static void share(Map<Block, Integer> result, double min, double max, Block... blocks) {
        double actual = total(result, blocks) / (double)N;
        assertTrue(actual >= min && actual <= max, () -> blocks[0] + " share " + actual);
    }

    @Test void saltCrustResistsEvenLateVeinsFromNeighbours() {
        Block whiteTerracotta = Blocks.DYED_TERRACOTTA.pick(net.minecraft.world.item.DyeColor.WHITE);
        for (var b : new Block[]{Blocks.ANDESITE, Blocks.DIORITE, Blocks.STONE, Blocks.GRAVEL, Blocks.COPPER_ORE,
                Blocks.IRON_ORE, Blocks.COAL_ORE, Blocks.MUD, Blocks.CLAY, Blocks.CALCITE, whiteTerracotta})
            assertTrue(BiomeSoil.evaporiteHost(b));
        for (double d : new double[]{6, 70}) {
            var crust = counts((x,z) -> BiomeSoil.saltSeam(42, x, z, d));
            // None of these four seam materials are in stone_ore_replaceables or base_stone_overworld.
            assertEquals(N, total(crust, Blocks.CALCITE, whiteTerracotta, Blocks.CLAY, Blocks.PACKED_MUD));
            share(crust, .85, .94, Blocks.CALCITE);
            share(crust, .04, .12, whiteTerracotta);
            share(crust, .005, .045, Blocks.CLAY, Blocks.PACKED_MUD);
            assertEquals(d <= 12, crust.containsKey(Blocks.PACKED_MUD));
        }
    }

    @Test void caveRoofsRootsAndArtificialGroundStayProtected() {
        for (var b : new Block[]{Blocks.AIR, Blocks.CAVE_AIR, Blocks.WATER, Blocks.LAVA, Blocks.ROOTED_DIRT,
                Blocks.OAK_LOG, Blocks.DIRT_PATH, Blocks.ICE, Blocks.DIAMOND_ORE, Blocks.OAK_PLANKS}) {
            assertFalse(BiomeSoil.soil(b));
            assertFalse(BiomeSoil.evaporiteHost(b));
        }
        for (var b : new Block[]{Blocks.AIR, Blocks.WATER, Blocks.LAVA, Blocks.GRAVEL, Blocks.SAND, Blocks.RED_SAND})
            assertFalse(BiomeSoil.supportsExposedMineral(b.defaultBlockState()));
        assertTrue(BiomeSoil.supportsExposedMineral(Blocks.TUFF.defaultBlockState()));
        assertFalse(BiomeSoil.soil(Blocks.GRAVEL)); // existing permafrost polygons are retained
        assertSame(Blocks.CLAY, BiomeSoil.subsoil(Blocks.MUD, "fen"));
        assertSame(Blocks.MUD, BiomeSoil.subsoil(Blocks.MUD, "mire"));
        assertSame(Blocks.TUFF, BiomeSoil.subsoil(Blocks.GRAVEL, "volcanic_field"));
        assertSame(Blocks.COARSE_DIRT, BiomeSoil.subsoil(Blocks.GRAVEL, "alpine_heath"));
    }

    @Test void oldAshHasRibsAndAColonisedMargin() {
        var n = new GradientNoise(1660);
        var ash = counts((x,z) -> BiomeSoil.volcanic(n,x,z,.10,0,0,.15,1));
        share(ash, .22, .32, Blocks.TUFF);
        share(ash, .15, .24, Blocks.BASALT, Blocks.SMOOTH_BASALT, Blocks.BLACKSTONE);
        share(ash, .20, .28, Blocks.COARSE_DIRT, Blocks.GRAVEL);
        share(ash, .20, .32, Blocks.GRASS_BLOCK, Blocks.MOSS_BLOCK, Blocks.PALE_MOSS_BLOCK);
        var margin = counts((x,z) -> BiomeSoil.volcanic(n,x,z,.10,0,0,.15,.43));
        assertTrue(total(margin, Blocks.GRASS_BLOCK, Blocks.MOSS_BLOCK, Blocks.PALE_MOSS_BLOCK)
                > total(ash, Blocks.GRASS_BLOCK, Blocks.MOSS_BLOCK, Blocks.PALE_MOSS_BLOCK));
    }

    @Test void grasslandsAndRidgesRespondToWindAndSnow() {
        var n = new GradientNoise(1709);
        var field = counts((x,z) -> BiomeSoil.steppe(n,x,z,.03,0,0));
        share(field, .18, .26, Blocks.COARSE_DIRT);
        share(field, .03, .05, Blocks.GRAVEL);
        assertFalse(field.containsKey(Blocks.CALCITE));
        assertTrue(counts((x,z) -> BiomeSoil.steppe(n,x,z,.51,-.25,0)).containsKey(Blocks.CALCITE));
        var heath = counts((x,z) -> BiomeSoil.heath(n,x,z,.20,0,0));
        share(heath, .15, .22, Blocks.PODZOL);
        share(heath, .08, .14, Blocks.MOSS_BLOCK);
        var ridge = counts((x,z) -> BiomeSoil.heath(n,x,z,.51,-.33,0));
        assertTrue(total(ridge, Blocks.GRAVEL, Blocks.ANDESITE) > N / 10);
        var bowl = counts((x,z) -> BiomeSoil.paramo(n,x,z,.06,.35,0,false));
        var peak = counts((x,z) -> BiomeSoil.paramo(n,x,z,.06,.35,0,true));
        assertFalse(bowl.containsKey(Blocks.TUFF));
        assertTrue(peak.containsKey(Blocks.TUFF));
        assertTrue(total(bowl, Blocks.MOSS_BLOCK, Blocks.PALE_MOSS_BLOCK) > N / 6);
    }

    @Test void marginsShareCornersEvenAcrossTheOrigin() {
        var west = new BiomeMargins.Field();
        var east = new BiomeMargins.Field();
        for (int j = -1; j <= 2; j++) for (int i = -1; i <= 2; i++) {
            if (i - 1 + j > 0) west.add(i, j, 1);
            if (i + j > 0) east.add(i, j, 1);
        }
        for (int z = 0; z <= 16; z++) {
            assertEquals(west.at(16,z), east.at(0,z));
            assertTrue(west.at(15,z) <= east.at(0,z) && east.at(0,z) <= east.at(1,z));
        }
        assertTrue(east.at(0,0) > 0 && east.at(0,0) < east.at(0,16));
    }

    @Test void taigaEntersDryPeatButNotTheSaturatedBank() {
        var n = new GradientNoise(41829);
        int grass = 0, unchanged = 0;
        for (int x = -48; x < 48; x++) for (int z = -48; z < 48; z++) {
            var old = BiomeSoil.mire(n,x,z,0,0);
            assertSame(old, BiomeSoil.mireEdge(n,x,z,0,0,0));
            assertSame(BiomeSoil.mire(n,x,z,0,.8), BiomeSoil.mireEdge(n,x,z,0,.8,.65));
            var fringe = BiomeSoil.mireEdge(n,x,z,0,0,.34);
            if (old == Blocks.MUD) assertSame(old, fringe);
            if (fringe == Blocks.GRASS_BLOCK) grass++;
            if (fringe == old) unchanged++;
        }
        assertTrue(grass > 1500 && unchanged > 1500);
    }

    @Test void badlandFinesLeaveBedrockAndScreeAlone() {
        var sand = new SemiDesertSoil.Profile(Blocks.SAND, 2, 1, 6, false);
        var scree = new SemiDesertSoil.Profile(Blocks.GRAVEL, 2, 0, 5, false);
        assertSame(sand, SemiDesertSoil.redApron(sand, 0));
        assertSame(scree, SemiDesertSoil.redApron(scree, .75));
        assertSame(Blocks.PACKED_MUD, SemiDesertSoil.redApron(sand, .20).top());
        assertSame(Blocks.TERRACOTTA, SemiDesertSoil.redApron(sand, .36).top());
        var red = SemiDesertSoil.redApron(sand, .5);
        assertSame(Blocks.RED_SAND, red.top());
        for (int d = sand.cover(); d <= sand.depth(); d++) assertSame(sand.layer(d), red.layer(d));
    }

    @Test void saturatedPeatAndDryLichenAreDistinct() {
        var n = new GradientNoise(-157);
        var fen = counts((x,z) -> BiomeSoil.fen(n,x,z,0,0));
        var mire = counts((x,z) -> BiomeSoil.mire(n,x,z,0,0));
        share(fen, .14, .20, Blocks.MUD);
        share(fen, .05, .09, Blocks.MOSS_BLOCK);
        share(mire, .10, .16, Blocks.PALE_MOSS_BLOCK);
        share(mire, .10, .16, Blocks.PODZOL);
        assertTrue(total(mire, Blocks.MOSS_BLOCK) > 5 * total(fen, Blocks.MOSS_BLOCK));
        var peat = counts((x,z) -> BiomeSoil.mire(n,x,z,.1,.65));
        assertTrue(total(peat, Blocks.MUD) > total(mire, Blocks.MUD));
        var hill = counts((x,z) -> BiomeSoil.tundra(n,x,z,-.3,0));
        var pan = counts((x,z) -> BiomeSoil.tundra(n,x,z,.3,.15));
        assertTrue(total(hill, Blocks.PALE_MOSS_BLOCK) > 2 * total(pan, Blocks.PALE_MOSS_BLOCK));
        assertTrue(total(hill, Blocks.MOSS_BLOCK) < total(pan, Blocks.MOSS_BLOCK));
    }

    @Test void forestSeedbedsAndWetChannelsFollowTheTerrain() {
        var n = new GradientNoise(25123);
        var open = counts((x,z) -> BiomeSoil.woodland(n,x,z,.05,0,0));
        assertEquals(N, total(open, Blocks.GRASS_BLOCK, Blocks.COARSE_DIRT));
        share(open, .62, .72, Blocks.GRASS_BLOCK);
        var crest = counts((x,z) -> BiomeSoil.monsoon(n,x,z,.15,-.3,0));
        var stream = counts((x,z) -> BiomeSoil.monsoon(n,x,z,.14,.3,.8));
        assertTrue(total(crest, Blocks.COARSE_DIRT) > total(stream, Blocks.COARSE_DIRT));
        assertTrue(total(crest, Blocks.MUD, Blocks.MOSS_BLOCK) < total(stream, Blocks.MUD, Blocks.MOSS_BLOCK));
        assertFalse(crest.containsKey(Blocks.MUD));
    }
}
